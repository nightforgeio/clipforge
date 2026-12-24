package com.clipforge.app

import android.content.Intent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material.icons.rounded.FiberManualRecord
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SdStorage
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.clipforge.core.data.AppGraph
import com.clipforge.core.data.StoragePolicy
import com.clipforge.core.data.formatBytes
import com.clipforge.core.data.formatDuration
import com.clipforge.core.ui.BigButton
import com.clipforge.core.ui.BrandLogo
import com.clipforge.core.ui.CfCard
import com.clipforge.core.ui.FeatureCard
import com.clipforge.core.ui.IconChip
import com.clipforge.core.ui.R
import com.clipforge.core.ui.heroGradient
import com.clipforge.feature.editor.PlayerActivity
import com.clipforge.feature.library.ThumbnailLoader
import com.clipforge.feature.recorder.Phase
import com.clipforge.feature.recorder.RecorderBus
import com.clipforge.feature.recorder.RecordingService
import com.clipforge.feature.recorder.ScreenshotRequestActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.material.icons.rounded.Movie

private data class HomeData(val recent: List<File> = emptyList(), val freeBytes: Long = 0L, val recordingBytes: Long = 0L)

@Composable
fun HomeScreen(
    onRecord: () -> Unit,
    onEdit: () -> Unit,
    onLibrary: () -> Unit,
    onCreate: () -> Unit,
    onVideoTool: (String) -> Unit,
    onFacecam: () -> Unit,
    onEditFile: (File) -> Unit,
    onWhatsNew: () -> Unit,
) {
    val context = LocalContext.current
    val recState by RecorderBus.state.collectAsStateWithLifecycle()
    val settings by AppGraph.settings.settings.collectAsStateWithLifecycle()
    var refresh by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refresh++ }
    var data by remember { androidx.compose.runtime.mutableStateOf(HomeData()) }
    LaunchedEffect(refresh) {
        data = withContext(Dispatchers.IO) {
            val files = AppGraph.recordingsDir.listFiles { f -> f.isFile && f.extension.equals("mp4", true) }.orEmpty()
            HomeData(files.sortedByDescending { it.lastModified() }.take(3), StoragePolicy.freeBytes(AppGraph.recordingsDir), files.sumOf { it.length() })
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Hero panel
        Box(
            Modifier.fillMaxWidth().background(heroGradient(), RoundedCornerShape(28.dp)).padding(20.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    BrandLogo(Modifier.size(64.dp))
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.home_hero_title), style = MaterialTheme.typography.headlineSmall)
                        Text("${stringResource(com.clipforge.app.R.string.app_name)} ${com.clipforge.app.BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    }
                }
                Text(stringResource(R.string.home_hero_body), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SummaryChip(Icons.Rounded.SdStorage, stringResource(R.string.home_storage_free, formatBytes(data.freeBytes)))
                    SummaryChip(Icons.Rounded.Movie, stringResource(R.string.home_storage_recordings, formatBytes(data.recordingBytes)))
                }
                BigButton(stringResource(R.string.home_quick_record), onRecord, Modifier.fillMaxWidth(), Icons.Rounded.FiberManualRecord, enabled = recState.phase == Phase.IDLE)
            }
        }

        if (recState.phase != Phase.IDLE) {
            CfCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(10.dp).clip(CircleShape).background(MaterialTheme.colorScheme.error))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.home_active_title), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.error)
                        Text(formatDuration(recState.elapsedMs), style = MaterialTheme.typography.titleLarge)
                    }
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (recState.phase == Phase.RECORDING || recState.phase == Phase.PAUSED) {
                            val paused = recState.phase == Phase.PAUSED
                            Button(onClick = { sendRecorder(context, if (paused) RecordingService.ACTION_RESUME else RecordingService.ACTION_PAUSE) }, Modifier.weight(1f)) {
                                Icon(if (paused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause, null, Modifier.size(18.dp)); Text(" " + stringResource(if (paused) R.string.action_resume else R.string.action_pause))
                            }
                        }
                        BigButton(stringResource(R.string.action_stop), { sendRecorder(context, RecordingService.ACTION_STOP) }, Modifier.weight(1f), Icons.Rounded.Stop, tonal = true)
                    }
                    TextButton(onClick = onRecord) { Text(stringResource(R.string.tab_record)) }
                }
            }
        }

        Text(stringResource(R.string.home_quick_actions), style = MaterialTheme.typography.titleMedium)
        val tiles = listOf(
            Triple(R.string.home_quick_screenshot, Icons.Rounded.PhotoCamera) {
                context.startActivity(Intent(context, ScreenshotRequestActivity::class.java))
            },
            Triple(R.string.home_quick_facecam, Icons.Rounded.Videocam) { onFacecam() },
            Triple(R.string.home_quick_compress, Icons.Rounded.SdStorage) { onVideoTool("COMPRESS") },
            Triple(R.string.home_quick_gif, Icons.Rounded.GraphicEq) { onVideoTool("GIF") },
            Triple(R.string.home_quick_edit, Icons.Rounded.ContentCut) { onEdit() },
            Triple(R.string.home_quick_create, Icons.Rounded.AutoAwesome) { onCreate() },
        )
        tiles.chunked(2).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEach { (labelRes, icon, action) ->
                    FeatureCard(stringResource(labelRes), icon, Modifier.weight(1f), onClick = action)
                }
            }
        }

        if (settings.lastSeenChangelog != "0.2.0") {
            CfCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(stringResource(R.string.home_whats_new_card), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                    Text(stringResource(R.string.home_whats_new_body), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        TextButton(onClick = onWhatsNew) { Text(stringResource(R.string.home_open_whats_new)) }
                        TextButton(onClick = { AppGraph.settings.update { it.copy(lastSeenChangelog = "0.2.0") } }) { Text(stringResource(R.string.action_ok)) }
                    }
                }
            }
        }

        CfCard(Modifier.fillMaxWidth(), onClick = onLibrary) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconChip(Icons.Rounded.SdStorage, container = MaterialTheme.colorScheme.tertiaryContainer, tint = MaterialTheme.colorScheme.onTertiaryContainer)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.home_storage_title), style = MaterialTheme.typography.titleMedium)
                        Text(stringResource(R.string.home_see_all), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    }
                }
                androidx.compose.material3.HorizontalDivider(Modifier.padding(top = 4.dp, bottom = 4.dp))
                Text(stringResource(R.string.home_storage_free, formatBytes(data.freeBytes)), style = MaterialTheme.typography.bodyMedium)
                Text(stringResource(R.string.home_storage_recordings, formatBytes(data.recordingBytes)), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.home_recent), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            TextButton(onClick = onLibrary) { Text(stringResource(R.string.home_see_all)) }
        }
        if (data.recent.isEmpty()) {
            Text(stringResource(R.string.home_no_recent), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            data.recent.forEach { f -> RecentFileCard(f, onEditFile) }
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun SummaryChip(icon: ImageVector, text: String) {
    Row(
        Modifier.clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.surface.copy(alpha = 0.65f)).padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
        Text(text, style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun RecentFileCard(file: File, onEdit: (File) -> Unit) {    val context = LocalContext.current
    var thumb by remember(file.absolutePath, file.lastModified()) { androidx.compose.runtime.mutableStateOf<android.graphics.Bitmap?>(null) }
    LaunchedEffect(file.absolutePath, file.lastModified()) {
        thumb = ThumbnailLoader.load(file, 200).bitmap
    }
    CfCard(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(92.dp, 58.dp).background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
                thumb?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) } ?: Icon(Icons.Rounded.PlayArrow, null)
            }
            Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                Text(file.nameWithoutExtension, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(formatBytes(file.length()), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row {
                    TextButton(onClick = {
                        try { context.startActivity(PlayerActivity.intent(context, android.net.Uri.fromFile(file).toString(), file.nameWithoutExtension)) } catch (_: Exception) {}
                    }) { Text(stringResource(R.string.editor_play)) }
                    TextButton(onClick = { onEdit(file) }) { Text(stringResource(R.string.library_edit)) }
                }
            }
        }
    }
}

private fun sendRecorder(context: android.content.Context, action: String) {
    try { context.startService(Intent(context, RecordingService::class.java).setAction(action)) } catch (_: Exception) {}
}
