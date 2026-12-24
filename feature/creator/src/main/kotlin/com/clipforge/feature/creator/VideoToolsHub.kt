package com.clipforge.feature.creator

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.BlurOn
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Colorize
import androidx.compose.material.icons.rounded.Compress
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SdStorage
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.VolumeOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.util.UnstableApi
import com.clipforge.core.data.AppGraph
import com.clipforge.core.data.AudioExtractor
import com.clipforge.core.data.GalleryExporter
import com.clipforge.core.data.GalleryResult
import com.clipforge.core.data.GifExporter
import com.clipforge.core.data.formatBytes
import com.clipforge.core.data.formatDuration
import com.clipforge.core.ui.BigButton
import com.clipforge.core.ui.CfCard
import com.clipforge.core.ui.ChoiceChips
import com.clipforge.core.ui.ConfirmDialog
import com.clipforge.core.ui.R
import com.clipforge.core.ui.SectionHeader
import com.clipforge.core.ui.SettingSlider
import com.clipforge.feature.editor.AspectMode
import com.clipforge.feature.editor.CensorSpec
import com.clipforge.feature.editor.Clip
import com.clipforge.feature.editor.EditorRepository
import com.clipforge.feature.editor.ExportOptions
import com.clipforge.feature.editor.ExportQuality
import com.clipforge.feature.editor.ExportRunner
import com.clipforge.feature.editor.ExportState
import com.clipforge.feature.editor.GreenScreenSpec
import com.clipforge.feature.editor.CaptionException
import com.clipforge.feature.editor.CaptionFailure
import com.clipforge.feature.editor.OfflineCaptioner
import com.clipforge.feature.editor.PlayerActivity
import com.clipforge.feature.editor.Project
import com.clipforge.feature.editor.ReverseRunner
import com.clipforge.feature.editor.Srt
import com.clipforge.feature.editor.StorageManagerPanel
import com.clipforge.feature.editor.createProjectFromFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class StudioTool(val key: String, val title: Int, val desc: Int, val icon: ImageVector) {
    COMPRESS("COMPRESS", R.string.st_compress_title, R.string.st_compress_desc, Icons.Rounded.Compress),
    GIF("GIF", R.string.st_gif_title, R.string.st_gif_desc, Icons.Rounded.GraphicEq),
    REVERSE("REVERSE", R.string.st_reverse_title, R.string.st_reverse_desc, Icons.Rounded.FastForward),
    CENSOR("CENSOR", R.string.st_censor_title, R.string.st_censor_desc, Icons.Rounded.BlurOn),
    GREEN("GREEN", R.string.st_green_title, R.string.st_green_desc, Icons.Rounded.Colorize),
    AUDIO("AUDIO", R.string.st_audio_title, R.string.st_audio_desc, Icons.Rounded.AudioFile),
    NOISE("NOISE", R.string.st_noise_title, R.string.st_noise_desc, Icons.Rounded.VolumeOff),
    CAPTIONS("CAPTIONS", R.string.st_captions_title, R.string.st_captions_desc, Icons.Rounded.Subtitles),
    PLAYER("PLAYER", R.string.st_player_title, R.string.st_player_desc, Icons.Rounded.PictureInPictureAlt),
    STORAGE("STORAGE", R.string.settings_storage_manager, R.string.settings_storage_manager_desc, Icons.Rounded.SdStorage),
}

data class StudioConfig(
    val shortSide: Int = 720,
    val quality: ExportQuality = ExportQuality.BALANCED,
    val fps: Int = 10,
    val gifWidth: Int = 360,
    val censor: CensorSpec = CensorSpec(enabled = true),
    val green: GreenScreenSpec = GreenScreenSpec(enabled = true),
    val languageTag: String = "en-US",
)

sealed interface StudioJob {
    data object Idle : StudioJob
    data class Running(val progress: Float) : StudioJob
    data class Done(val file: File) : StudioJob
    data class Failed(val message: String) : StudioJob
}

@androidx.annotation.OptIn(UnstableApi::class)
class VideoToolsViewModel(app: Application) : AndroidViewModel(app) {
    private val _state = kotlinx.coroutines.flow.MutableStateFlow<StudioJob>(StudioJob.Idle)
    val state = _state
    private val _srtFile = kotlinx.coroutines.flow.MutableStateFlow<File?>(null)
    val srtFile = _srtFile

    private val runner = ExportRunner(app)
    private val reverseRunner = ReverseRunner(app)
    private var job: Job? = null
    private var captioner: OfflineCaptioner? = null

    private fun str(id: Int, vararg args: Any): String = getApplication<Application>().getString(id, *args)

    fun start(tool: StudioTool, uriString: String, cfg: StudioConfig) {
        if (_state.value is StudioJob.Running || uriString.isBlank()) return
        cancelInternal()
        _srtFile.value = null
        when (tool) {
            StudioTool.COMPRESS, StudioTool.CENSOR, StudioTool.GREEN, StudioTool.NOISE -> runMp4Job(uriString, tool, cfg)
            StudioTool.GIF -> runGifJob(uriString, cfg)
            StudioTool.REVERSE -> runReverseJob(uriString, cfg)
            StudioTool.AUDIO -> runAudioJob(uriString)
            StudioTool.CAPTIONS -> runCaptionJob(uriString, cfg)
            else -> Unit
        }
    }

    private fun timestamp() = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())

    private fun mapExport(st: ExportState, onDone: ((File) -> Unit)? = null) {
        when (st) {
            is ExportState.Running -> _state.value = StudioJob.Running(st.progress)
            is ExportState.Done -> { onDone?.invoke(st.file); _state.value = StudioJob.Done(st.file) }
            is ExportState.Failed -> _state.value = StudioJob.Failed(st.message)
            ExportState.Idle -> _state.value = StudioJob.Idle
        }
    }

    private fun runMp4Job(uriString: String, tool: StudioTool, cfg: StudioConfig) {
        job = viewModelScope.launch {
            try {
                val uri = Uri.parse(uriString)
                val clip = withContext(Dispatchers.IO) { EditorRepository.probeVideo(getApplication(), uri) }
                    ?: throw IllegalArgumentException(str(R.string.st_err_read_video))
                val base = sourceBaseName(getApplication(), uri)
                val proj = Project(
                    name = base,
                    clips = listOf(clip),
                    aspect = AspectMode.ORIGINAL,
                    censor = if (tool == StudioTool.CENSOR) cfg.censor.copy(enabled = true) else CensorSpec(),
                    greenScreen = if (tool == StudioTool.GREEN) cfg.green.copy(enabled = true) else GreenScreenSpec(),
                    denoiseAudio = tool == StudioTool.NOISE,
                )
                val suffix = when (tool) {
                    StudioTool.COMPRESS -> "compressed"; StudioTool.CENSOR -> "censored"; StudioTool.GREEN -> "greenscreen"; else -> "denoised"
                }
                val out = File(AppGraph.exportsDir, "${base}_${suffix}_${timestamp()}.mp4")
                runner.start(proj, ExportOptions(cfg.shortSide, cfg.quality), out) { st -> mapExport(st) }
            } catch (e: Exception) {
                _state.value = StudioJob.Failed(e.message ?: str(R.string.st_err_read_video))
            }
        }
    }

    private fun runGifJob(uriString: String, cfg: StudioConfig) {
        job = viewModelScope.launch {
            try {
                val f = GifExporter.export(getApplication(), Uri.parse(uriString), widthPx = cfg.gifWidth, fps = cfg.fps) { p ->
                    _state.value = StudioJob.Running(p)
                }
                _state.value = StudioJob.Done(f)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = StudioJob.Failed(e.message ?: str(R.string.st_err_gif))
            }
        }
    }

    private fun runReverseJob(uriString: String, cfg: StudioConfig) {
        val base = sourceBaseName(getApplication(), Uri.parse(uriString))
        val out = File(AppGraph.exportsDir, "${base}_reverse_${timestamp()}.mp4")
        reverseRunner.start(Uri.parse(uriString), cfg.shortSide, cfg.fps, out) { st -> mapExport(st) }
    }

    private fun runAudioJob(uriString: String) {
        job = viewModelScope.launch {
            try {
                _state.value = StudioJob.Running(0.3f)
                val f = withContext(Dispatchers.IO) { AudioExtractor.extract(getApplication(), Uri.parse(uriString)) }
                _state.value = StudioJob.Done(f)
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { _state.value = StudioJob.Failed(e.message ?: str(R.string.st_err_audio)) }
        }
    }

    private fun runCaptionJob(uriString: String, cfg: StudioConfig) {
        job = viewModelScope.launch {
            try {
                val uri = Uri.parse(uriString)
                val clip = withContext(Dispatchers.IO) { EditorRepository.probeVideo(getApplication(), uri) }
                    ?: throw IllegalArgumentException(str(R.string.st_err_read_video))
                val base = sourceBaseName(getApplication(), uri)
                val baseProject = Project(name = base, clips = listOf(clip))
                val cap = OfflineCaptioner(getApplication())
                captioner = cap
                val generated = cap.generate(baseProject, cfg.languageTag) { done, total ->
                    _state.value = StudioJob.Running((done.toFloat() / total.coerceAtLeast(1)) * 0.5f)
                }
                if (generated.isEmpty()) throw CaptionException(CaptionFailure.NO_AUDIO)
                val srt = File(AppGraph.exportsDir, "${base}_captions_${timestamp()}.srt")
                withContext(Dispatchers.IO) { srt.writeText(Srt.format(generated)) }
                _srtFile.value = srt
                val out = File(AppGraph.exportsDir, "${base}_captioned_${timestamp()}.mp4")
                runner.start(baseProject.copy(overlays = generated), ExportOptions(cfg.shortSide.coerceAtMost(1080), cfg.quality), out) { st ->
                    when (st) {
                        is ExportState.Running -> _state.value = StudioJob.Running(0.5f + st.progress * 0.5f)
                        is ExportState.Done -> _state.value = StudioJob.Done(st.file)
                        is ExportState.Failed -> _state.value = StudioJob.Failed(st.message)
                        ExportState.Idle -> Unit
                    }
                }
            } catch (e: CaptionException) {
                _state.value = StudioJob.Failed(str(captionFailureRes(e.reason)))
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { _state.value = StudioJob.Failed(e.message ?: str(R.string.st_err_caption)) }
        }
    }


    fun cancel() {
        cancelInternal()
        _state.value = StudioJob.Idle
        _srtFile.value = null
    }

    /** Drops any result/error from the previous tool when the user switches screens. */
    fun onToolChanged() {
        cancelInternal()
        _state.value = StudioJob.Idle
        _srtFile.value = null
    }

    fun reset() {
        if (_state.value !is StudioJob.Running) { _state.value = StudioJob.Idle; _srtFile.value = null }
    }

    private fun cancelInternal() {
        job?.cancel(); job = null
        runner.cancel()
        reverseRunner.cancel()
        captioner?.cancel(); captioner = null
    }

    override fun onCleared() {
        cancelInternal()
        super.onCleared()
    }
}

private data class SourceMeta(val name: String, val durationMs: Long, val w: Int, val h: Int)

private fun sourceBaseName(context: Context, uri: Uri): String {
    var name = uri.lastPathSegment?.substringAfterLast('/') ?: "video"
    if (uri.scheme == "content") {
        try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) name = c.getString(0) ?: name
            }
        } catch (_: Exception) {}
    }
    return name.substringBeforeLast('.').replace(Regex("[^A-Za-z0-9._-]+"), "_").ifBlank { "video" }
}

private suspend fun loadSourceMeta(context: Context, uriString: String): SourceMeta? = withContext(Dispatchers.IO) {
    if (uriString.isBlank()) return@withContext null
    val uri = Uri.parse(uriString)
    val clip = EditorRepository.probeVideo(context, uri) ?: return@withContext null
    var name = sourceBaseName(context, uri)
    runCatching { context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) name = c.getString(0) ?: name } }
    SourceMeta(name, clip.sourceDurationMs, clip.width, clip.height)
}

internal fun parseStudioSeed(seed: String?): Pair<String, String> {
    if (seed.isNullOrBlank() || seed == "STUDIO") return "" to ""
    val parts = seed.split('|', limit = 2)
    val toolKey = parts[0]
    val valid = StudioTool.entries.any { it.key == toolKey }
    return (if (valid) toolKey else "") to parts.getOrNull(1).orEmpty()
}

private fun captionFailureRes(r: CaptionFailure): Int = when (r) {
    CaptionFailure.ANDROID_13 -> R.string.caption_fail_android13
    CaptionFailure.NO_SERVICE -> R.string.caption_fail_service
    CaptionFailure.MODEL_UNAVAILABLE -> R.string.caption_fail_model
    CaptionFailure.MIC_PERMISSION -> R.string.caption_fail_mic
    CaptionFailure.NO_AUDIO -> R.string.caption_fail_audio
    CaptionFailure.BUSY -> R.string.caption_fail_busy
    CaptionFailure.GENERIC -> R.string.caption_fail_generic
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun VideoToolsHub(seed: String?, snackbar: SnackbarHostState, onOpenProject: (String) -> Unit, onBack: () -> Unit) {
    val parsed = remember(seed) { parseStudioSeed(seed) }
    var activeKey by rememberSaveable(seed) { mutableStateOf(parsed.first) }
    var videoUri by rememberSaveable(seed) { mutableStateOf(parsed.second) }
    val vm: VideoToolsViewModel = viewModel()
    val state by vm.state.collectAsStateWithLifecycle()
    val srtFile by vm.srtFile.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    // Tool option state
    var shortSide by rememberSaveable { mutableIntStateOf(720) }
    var quality by remember { mutableStateOf(ExportQuality.BALANCED) }
    var fps by rememberSaveable { mutableIntStateOf(10) }
    var gifWidth by rememberSaveable { mutableIntStateOf(360) }
    var censorMode by rememberSaveable { mutableIntStateOf(1) }
    var censorPreset by rememberSaveable { mutableStateOf("tl") }
    var censorWidth by remember { mutableStateOf(0.3f) }
    var censorStrength by remember { mutableStateOf(0.55f) }
    var keyColor by remember { mutableStateOf(0xFF00FF00.toInt()) }
    var bgColor by remember { mutableStateOf(0xFF15151E.toInt()) }
    var bgImage by rememberSaveable { mutableStateOf("") }
    var similarity by remember { mutableStateOf(0.45f) }
    var captionLang by rememberSaveable { mutableStateOf("en-US") }
    var confirmClearSource by remember { mutableStateOf(false) }

    val pickVideo = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            EditorRepository.keepAccess(context, uri)
            videoUri = uri.toString()
            vm.reset()
        }
    }
    val pickBg = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) { EditorRepository.keepAccess(context, uri); bgImage = uri.toString() }
    }
    var pendingGalleryFile by remember { mutableStateOf<File?>(null) }
    val galleryPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val f = pendingGalleryFile
        pendingGalleryFile = null
        if (granted && f != null) scope.launch {
            val msg = when (val r = GalleryExporter.copy(context, f)) {
                is GalleryResult.Success -> context.getString(R.string.library_saved) + " " + r.location
                GalleryResult.NeedsLegacyPermission -> context.getString(R.string.library_storage_permission_needed)
                is GalleryResult.Failure -> r.message
            }
            snackbar.showSnackbar(msg)
        } else if (!granted) scope.launch { snackbar.showSnackbar(context.getString(R.string.st_gallery_permission_denied)) }
    }
    fun saveGallery(file: File) {
        scope.launch {
            when (val r = GalleryExporter.copy(context, file)) {
                is GalleryResult.Success -> snackbar.showSnackbar(context.getString(R.string.library_saved) + " " + r.location)
                GalleryResult.NeedsLegacyPermission -> {
                    pendingGalleryFile = file
                    galleryPermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                }
                is GalleryResult.Failure -> snackbar.showSnackbar(r.message)
            }
        }
    }

    // Keep tool-specific choices valid when switching between tools (e.g. Reverse only offers 12/15/24 fps and 480/720p).
    LaunchedEffect(activeKey) {
        when (activeKey) {
            StudioTool.GIF.key -> if (fps !in listOf(8, 10, 15)) fps = 10
            StudioTool.REVERSE.key -> {
                if (fps !in listOf(12, 15, 24)) fps = 15
                if (shortSide !in listOf(480, 720)) shortSide = 480
            }
            StudioTool.COMPRESS.key, StudioTool.NOISE.key, StudioTool.CAPTIONS.key ->
                if (shortSide !in listOf(480, 720, 1080)) shortSide = 720
        }
    }

    BackHandler(enabled = activeKey.isNotEmpty()) { vm.onToolChanged(); activeKey = "" }

    val activeTool = StudioTool.entries.firstOrNull { it.key == activeKey }
    if (activeTool == null) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.vt_studio_intro), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            val st = state
            if (st is StudioJob.Running) {
                CfCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.st_running_banner, (st.progress * 100).toInt()), style = MaterialTheme.typography.titleSmall)
                        LinearProgressIndicator(progress = { st.progress }, Modifier.fillMaxWidth())
                        TextButton(onClick = { vm.cancel() }) { Text(stringResource(R.string.action_cancel)) }
                    }
                }
            }
            val tools = StudioTool.entries
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp), maxItemsInEachRow = 2) {
                tools.forEach { t ->
                    CfCard(Modifier.weight(1f).defaultMinSize(minHeight = 126.dp), onClick = { vm.onToolChanged(); activeKey = t.key }) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(t.icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(28.dp))
                            Text(stringResource(t.title), style = MaterialTheme.typography.titleSmall, maxLines = 2)
                            Text(stringResource(t.desc), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
            TextButton(onClick = onBack, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(stringResource(R.string.action_back)) }
        }
        return
    }

    if (activeTool == StudioTool.STORAGE) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            SubHeader(stringResource(activeTool.title), { vm.onToolChanged(); activeKey = "" })
            StorageManagerPanel(Modifier.padding(16.dp))
        }
        return
    }

    val meta by produceState<SourceMeta?>(null, videoUri) { value = loadSourceMeta(context, videoUri) }
    val canRun = videoUri.isNotBlank() && state !is StudioJob.Running && (activeTool != StudioTool.CAPTIONS || Build.VERSION.SDK_INT >= 33)

    fun runTool() {
        val cfg = StudioConfig(
            shortSide = shortSide, quality = quality,
            fps = fps,
            gifWidth = gifWidth,
            censor = run {
                val w = censorWidth.coerceIn(0.05f, 1f)
                val (x, y) = when (censorPreset) {
                    "tl" -> 0.05f to 0.06f; "tr" -> (0.95f - w).coerceAtLeast(0f) to 0.06f
                    "center" -> ((1f - w) / 2f) to 0.39f; "bl" -> 0.05f to 0.72f; else -> (0.95f - w).coerceAtLeast(0f) to 0.72f
                }
                CensorSpec(enabled = true, x = x, y = y, width = w, height = if (w >= 0.98f) 1f else 0.22f, mode = censorMode, strength = censorStrength)
            },
            green = GreenScreenSpec(enabled = true, keyColor = keyColor, similarity = similarity, backgroundColor = bgColor, backgroundImageUri = bgImage.ifBlank { null }),
            languageTag = captionLang,
        )
        vm.start(activeTool, videoUri, cfg)
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SubHeader(stringResource(activeTool.title), { vm.onToolChanged(); activeKey = "" })

        CfCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(activeTool.desc), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (videoUri.isBlank()) {
                    Text(stringResource(R.string.st_no_source), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    Text(meta?.name ?: sourceBaseName(context, Uri.parse(videoUri)), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (meta != null) Text("${meta!!.w}×${meta!!.h} · ${formatDuration(meta!!.durationMs)}", style = MaterialTheme.typography.bodySmall)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    BigButton(stringResource(if (videoUri.isBlank()) R.string.st_choose_video else R.string.st_change_video), { pickVideo.launch(arrayOf("video/*")) }, Modifier.weight(1f), Icons.Rounded.Movie, tonal = true, enabled = state !is StudioJob.Running)
                    if (videoUri.isNotBlank()) TextButton(onClick = { confirmClearSource = true }, enabled = state !is StudioJob.Running, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.action_delete)) }
                }
            }
        }

        when (activeTool) {
            StudioTool.COMPRESS -> {
                SectionHeader(stringResource(R.string.editor_export_resolution))
                ChoiceChips(options = listOf(480, 720, 1080).map { it to "${it}p" }, selected = shortSide, onSelect = { shortSide = it })
                SectionHeader(stringResource(R.string.editor_export_quality))
                ChoiceChips(options = listOf(ExportQuality.SMALL to stringResource(R.string.quality_small), ExportQuality.BALANCED to stringResource(R.string.quality_balanced), ExportQuality.HIGH to stringResource(R.string.quality_high)), selected = quality, onSelect = { quality = it })
            }
            StudioTool.GIF -> {
                ChoiceChips(stringResource(R.string.design_width), listOf(240, 360, 480).map { it to "${it}px" }, gifWidth, { gifWidth = it })
                ChoiceChips(stringResource(R.string.rec_fps), listOf(8, 10, 15).map { it to "$it fps" }, fps, { fps = it })
            }
            StudioTool.REVERSE -> {
                Text(stringResource(R.string.st_reverse_note), Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
                ChoiceChips(stringResource(R.string.rec_fps), listOf(12, 15, 24).map { it to "$it fps" }, fps, { fps = it })
                ChoiceChips(stringResource(R.string.editor_export_resolution), listOf(480, 720).map { it to "${it}p" }, shortSide, { shortSide = it })
            }
            StudioTool.CENSOR -> {
                ChoiceChips(stringResource(R.string.fx_censor_mode), listOf(1 to stringResource(R.string.fx_mosaic), 0 to stringResource(R.string.fx_blur), 2 to stringResource(R.string.fx_solid_bar)), censorMode, { censorMode = it })
                ChoiceChips(stringResource(R.string.fx_preset_position), listOf("tl" to stringResource(R.string.fx_top_left), "tr" to stringResource(R.string.fx_top_right), "center" to stringResource(R.string.fx_center), "bl" to stringResource(R.string.fx_bottom_left), "br" to stringResource(R.string.fx_bottom_right)), censorPreset, { censorPreset = it })
                ChoiceChips(stringResource(R.string.design_width), listOf(0.25f, 0.35f, 0.5f, 1f).map { it to "${(it * 100).toInt()}%" }, censorWidth, { censorWidth = it })
                SettingSlider(stringResource(R.string.fx_strength), "${(censorStrength * 100).toInt()}%", censorStrength, 0.05f..1f, { censorStrength = it })
            }
            StudioTool.GREEN -> {
                val keys = listOf(0xFF00FF00.toInt() to R.string.fx_green, 0xFF0000FF.toInt() to R.string.fx_blue, 0xFFFF00FF.toInt() to R.string.fx_magenta)
                ChoiceChips(stringResource(R.string.fx_key_color), keys.map { it.first to stringResource(it.second) }, keyColor, { keyColor = it })
                SettingSlider(stringResource(R.string.fx_similarity), "${(similarity * 100).toInt()}%", similarity, 0.15f..0.9f, { similarity = it })
                val bgs = listOf(0xFF15151E.toInt() to R.string.fx_bg_dark, 0xFFFFFFFF.toInt() to R.string.fx_white, 0xFF5138D8.toInt() to R.string.fx_purple, 0xFFB84A16.toInt() to R.string.fx_orange, 0xFF007C80.toInt() to R.string.fx_teal)
                ChoiceChips(stringResource(R.string.fx_background_replace), bgs.map { it.first to stringResource(it.second) }, bgColor, { bgColor = it; bgImage = "" })
                BigButton(stringResource(if (bgImage.isBlank()) R.string.fx_pick_bg_image else R.string.fx_change_bg_image), { pickBg.launch(arrayOf("image/*")) }, Modifier.fillMaxWidth().padding(horizontal = 16.dp), Icons.Rounded.Colorize, tonal = true)
            }
            StudioTool.AUDIO -> Text(stringResource(R.string.st_audio_note), Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            StudioTool.NOISE -> {
                ChoiceChips(stringResource(R.string.editor_export_resolution), listOf(480, 720, 1080).map { it to "${it}p" }, shortSide, { shortSide = it })
                Text(stringResource(R.string.editor_denoise_desc), Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            StudioTool.CAPTIONS -> {
                ChoiceChips(stringResource(R.string.editor_caption_language), listOf("en-US" to "English", "hi-IN" to "हिन्दी"), captionLang, { captionLang = it }, enabled = state !is StudioJob.Running)
                ChoiceChips(stringResource(R.string.editor_export_resolution), listOf(480, 720, 1080).map { it to "${it}p" }, shortSide, { shortSide = it })
                if (Build.VERSION.SDK_INT < 33) Text(stringResource(R.string.caption_fail_android13), Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                else Text(stringResource(R.string.st_caption_output_note), Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            StudioTool.PLAYER -> {
                Text(stringResource(R.string.st_player_note), Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodyMedium)
                BigButton(stringResource(R.string.library_play_app), {
                    if (videoUri.isNotBlank()) {
                        val u = Uri.parse(videoUri)
                        val playUri = if (u.scheme == "file") u.toString() else videoUri
                        context.startActivity(PlayerActivity.intent(context, playUri, meta?.name ?: "Video"))
                    }
                }, Modifier.fillMaxWidth().padding(16.dp), Icons.Rounded.PlayArrow, enabled = videoUri.isNotBlank())
            }
            else -> Unit
        }

        if (activeTool != StudioTool.PLAYER) {
            when (val s = state) {
                is StudioJob.Running -> CfCard(Modifier.fillMaxWidth().padding(16.dp)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(stringResource(R.string.st_running_percent, (s.progress * 100).toInt()), style = MaterialTheme.typography.titleSmall)
                        LinearProgressIndicator(progress = { s.progress.coerceIn(0f, 1f) }, Modifier.fillMaxWidth())
                        BigButton(stringResource(R.string.action_cancel), { vm.cancel() }, Modifier.fillMaxWidth(), tonal = true)
                    }
                }
                is StudioJob.Failed -> CfCard(Modifier.fillMaxWidth().padding(16.dp)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(s.message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            TextButton(onClick = { runTool() }, enabled = canRun) { Text(stringResource(R.string.st_retry)) }
                            TextButton(onClick = { vm.reset() }) { Text(stringResource(R.string.action_ok)) }
                        }
                    }
                }
                is StudioJob.Done -> StudioResultCard(
                    file = s.file, srt = srtFile,
                    onGallery = { saveGallery(s.file) },
                    onShareError = { scope.launch { snackbar.showSnackbar(context.getString(R.string.library_share_failed)) } },
                    onOpenEditor = if (s.file.extension.equals("mp4", true)) ({ scope.launch {
                        val id = createProjectFromFile(context, s.file)
                        if (id != null) onOpenProject(id) else snackbar.showSnackbar(context.getString(R.string.editor_import_failed))
                    } }) else null,
                    onReset = { vm.reset() },
                )
                else -> BigButton(stringResource(R.string.st_run_button), { runTool() }, Modifier.fillMaxWidth().padding(16.dp), Icons.Rounded.PlayArrow, enabled = canRun)
            }
        }
    }

    if (confirmClearSource) {
        ConfirmDialog(stringResource(R.string.st_remove_source_title), nullSafeClearText(), stringResource(R.string.action_ok), { videoUri = ""; confirmClearSource = false }, { confirmClearSource = false })
    }
}

@Composable
private fun nullSafeClearText(): String = stringResource(R.string.st_remove_source_msg)

@Composable
private fun StudioResultCard(file: File, srt: File?, onGallery: () -> Unit, onShareError: () -> Unit, onOpenEditor: (() -> Unit)?, onReset: () -> Unit) {
    val context = LocalContext.current
    CfCard(Modifier.fillMaxWidth().padding(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.editor_export_done), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.tertiary)
            Text("${file.name} · ${formatBytes(file.length())}", style = MaterialTheme.typography.bodyMedium)
            BigButton(stringResource(R.string.library_save_gallery), onGallery, Modifier.fillMaxWidth())
            BigButton(stringResource(R.string.library_share), { if (!shareStudioFile(context, file)) onShareError() }, Modifier.fillMaxWidth(), Icons.Rounded.Share, tonal = true)
            if (onOpenEditor != null) BigButton(stringResource(R.string.library_edit), onOpenEditor, Modifier.fillMaxWidth(), Icons.Rounded.Movie, tonal = true)
            if (srt != null) {
                Text(stringResource(R.string.st_srt_file, srt.name), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = { if (!shareStudioFile(context, srt)) onShareError() }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.st_share_srt)) }
            }
            TextButton(onClick = onReset, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.action_ok)) }
        }
    }
}

private fun shareStudioFile(context: Context, file: File): Boolean {
    return try {
        val uri = FileProvider.getUriForFile(context, AppGraph.fileProviderAuthority, file)
        val send = Intent(Intent.ACTION_SEND).setType(GalleryExporter.mimeFor(file)).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (_: Exception) { false }
}
