package com.clipforge.feature.editor

import android.app.Application
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.util.UnstableApi
import com.clipforge.core.data.AppGraph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/* ---------- Projects list ---------- */

class EditorHomeViewModel(app: Application) : AndroidViewModel(app) {
    private val _projects = MutableStateFlow<List<Project>>(emptyList())
    val projects: StateFlow<List<Project>> = _projects.asStateFlow()
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()
    private val _failed = MutableStateFlow(false)
    val failed: StateFlow<Boolean> = _failed.asStateFlow()

    fun refresh() { viewModelScope.launch { _projects.value = withContext(Dispatchers.IO) { EditorRepository.list() } } }
    fun dismissFailure() { _failed.value = false }

    fun create(uris: List<Uri>, name: String, onDone: (String) -> Unit) {
        if (uris.isEmpty() || _busy.value) return
        _busy.value = true
        viewModelScope.launch {
            val p = EditorRepository.createFromUris(getApplication(), uris, name)
            _busy.value = false
            if (p == null) _failed.value = true else onDone(p.id)
        }
    }

    fun delete(id: String) { viewModelScope.launch { withContext(Dispatchers.IO) { EditorRepository.delete(id) }; refresh() } }
    fun rename(id: String, name: String) {
        viewModelScope.launch { withContext(Dispatchers.IO) { EditorRepository.load(id)?.let { EditorRepository.save(it.copy(name = name.ifBlank { it.name })) } }; refresh() }
    }
}

/* ---------- Single project editor ---------- */

sealed interface EditorMessage {
    data object NothingToSplit : EditorMessage
    data object NothingToCut : EditorMessage
    data object FreezeFailed : EditorMessage
    data object ImportFailed : EditorMessage
    data object AudioImportFailed : EditorMessage
    data object VoiceFailed : EditorMessage
    data object SourceMissing : EditorMessage
    data class SrtSaved(val file: File) : EditorMessage
    data class SrtImported(val count: Int) : EditorMessage
    data class Exported(val file: File) : EditorMessage
    data class ExportFailed(val detail: String) : EditorMessage
    data object NothingToHighlight : EditorMessage
}

@OptIn(FlowPreview::class)
@UnstableApi
class EditorViewModel(app: Application, private val projectId: String) : AndroidViewModel(app) {
    private var history: History<Project>? = null
    private var lastKey: String? = null
    private var lastEditAt = 0L

    private val _project = MutableStateFlow<Project?>(null)
    val project: StateFlow<Project?> = _project.asStateFlow()
    private val _canUndo = MutableStateFlow(false)
    val canUndo: StateFlow<Boolean> = _canUndo.asStateFlow()
    private val _canRedo = MutableStateFlow(false)
    val canRedo: StateFlow<Boolean> = _canRedo.asStateFlow()
    private val _missing = MutableStateFlow<Set<String>>(emptySet())
    val missingClips: StateFlow<Set<String>> = _missing.asStateFlow()
    private val _loadFailed = MutableStateFlow(false)
    val loadFailed: StateFlow<Boolean> = _loadFailed.asStateFlow()
    private val _message = MutableStateFlow<EditorMessage?>(null)
    val message: StateFlow<EditorMessage?> = _message.asStateFlow()
    private val _export = MutableStateFlow<ExportState>(ExportState.Idle)
    val export: StateFlow<ExportState> = _export.asStateFlow()
    private val _recording = MutableStateFlow(false)
    val recordingVoice: StateFlow<Boolean> = _recording.asStateFlow()
    private val _captionState = MutableStateFlow<CaptionState>(CaptionState.Idle)
    val captionState: StateFlow<CaptionState> = _captionState.asStateFlow()
    private var captionJob: Job? = null
    private var activeCaptioner: OfflineCaptioner? = null

    private val runner = ExportRunner(app)
    private var recorder: MediaRecorder? = null
    private var recordFile: File? = null
    private var recordStartMs = 0L

    init {
        viewModelScope.launch {
            val p = withContext(Dispatchers.IO) { EditorRepository.load(projectId) }
            if (p == null) { _loadFailed.value = true; return@launch }
            history = History(p)
            _project.value = p
            _missing.value = withContext(Dispatchers.IO) { p.clips.filterNot { EditorRepository.isAvailable(getApplication(), it.uri) }.map { it.id }.toSet() }
        }
        // Autosave: any change is written (atomically) shortly after the user stops editing.
        viewModelScope.launch {
            _project.filterNotNull().debounce(700).collect { p -> withContext(Dispatchers.IO) { runCatching { EditorRepository.save(p) } } }
        }
    }

    fun say(m: EditorMessage) { _message.value = m }
    fun consumeMessage() { _message.value = null }

    /** Applies an edit. Edits with the same [coalesceKey] within ~1.2 s (slider drags) become one undo step. */
    fun edit(coalesceKey: String? = null, transform: (Project) -> Project?) {
        val h = history ?: return
        val next = transform(h.current) ?: return
        val now = System.currentTimeMillis()
        if (coalesceKey != null && coalesceKey == lastKey && now - lastEditAt < 1200) h.replace(next) else h.push(next)
        lastKey = coalesceKey; lastEditAt = now
        publish()
    }

    fun undo() { history?.undo(); lastKey = null; publish() }
    fun redo() { history?.redo(); lastKey = null; publish() }

    private fun publish() {
        val h = history ?: return
        _project.value = h.current
        _canUndo.value = h.canUndo
        _canRedo.value = h.canRedo
    }

    fun rename(name: String) = edit { it.copy(name = name.ifBlank { it.name }) }

    fun addVideos(uris: List<Uri>) {
        viewModelScope.launch {
            val clips = withContext(Dispatchers.IO) { uris.mapNotNull { u -> EditorRepository.keepAccess(getApplication(), u); EditorRepository.probeVideo(getApplication(), u) } }
            if (clips.isEmpty()) say(EditorMessage.ImportFailed) else edit { TimelineOps.append(it, clips) }
        }
    }

    fun addMusic(uri: Uri) {
        viewModelScope.launch {
            val info = withContext(Dispatchers.IO) { EditorRepository.keepAccess(getApplication(), uri); EditorRepository.probeAudio(getApplication(), uri) }
            if (info == null) say(EditorMessage.AudioImportFailed)
            else edit { it.copy(audio = it.audio + AudioItem(kind = AudioKind.MUSIC, uri = uri.toString(), label = info.second, durationMs = info.first, volume = 0.6f)) }
        }
    }

    fun freezeAt(timelineMs: Long) {
        val p = _project.value ?: return
        val (i, off) = TimelineOps.locate(p, timelineMs) ?: return
        val clip = p.clips[i]
        if (clip.isImage) return
        viewModelScope.launch {
            val saved = withContext(Dispatchers.IO) {
                val r = MediaMetadataRetriever()
                try {
                    r.setDataSource(getApplication(), Uri.parse(clip.uri))
                    val bmp = r.getFrameAtTime(TimelineOps.sourceMs(clip, off) * 1000, MediaMetadataRetriever.OPTION_CLOSEST) ?: return@withContext null
                    val f = File(AppGraph.draftsMediaDir, "freeze_${newId()}.png")
                    f.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    Triple(f, bmp.width, bmp.height)
                } catch (e: Exception) { null } finally { runCatching { r.release() } }
            }
            if (saved == null) { say(EditorMessage.FreezeFailed); return@launch }
            val changed = _project.value?.let { TimelineOps.insertFreeze(it, timelineMs, Uri.fromFile(saved.first).toString(), saved.second, saved.third) }
            if (changed == null) say(EditorMessage.NothingToSplit) else edit { TimelineOps.insertFreeze(it, timelineMs, Uri.fromFile(saved.first).toString(), saved.second, saved.third) }
        }
    }

    /* --- voiceover --- */

    fun startVoiceover(atTimelineMs: Long) {
        if (_recording.value) return
        try {
            val f = File(AppGraph.draftsMediaDir, "voice_${newId()}.m4a")
            val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(getApplication()) else @Suppress("DEPRECATION") MediaRecorder()
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioSamplingRate(44100); r.setAudioEncodingBitRate(128_000)
            r.setOutputFile(f.absolutePath)
            r.prepare(); r.start()
            recorder = r; recordFile = f; recordStartMs = atTimelineMs
            _recording.value = true
        } catch (e: Exception) {
            recorder?.release(); recorder = null
            say(EditorMessage.VoiceFailed)
        }
    }

    fun stopVoiceover() {
        val r = recorder ?: return
        val f = recordFile ?: return
        recorder = null; _recording.value = false
        val ok = try { r.stop(); true } catch (e: Exception) { false } finally { runCatching { r.release() } }
        if (!ok) { f.delete(); say(EditorMessage.VoiceFailed); return }
        viewModelScope.launch {
            val info = withContext(Dispatchers.IO) { EditorRepository.probeAudio(getApplication(), Uri.fromFile(f)) }
            if (info == null) { say(EditorMessage.VoiceFailed); return@launch }
            edit { it.copy(audio = it.audio + AudioItem(kind = AudioKind.VOICEOVER, uri = Uri.fromFile(f).toString(), label = f.name, durationMs = info.first, startMs = recordStartMs)) }
        }
    }

    /* --- captions --- */

    fun exportSrt() {
        val p = _project.value ?: return
        viewModelScope.launch {
            val f = withContext(Dispatchers.IO) {
                File(AppGraph.exportsDir, "${safeName(p.name)}.srt").also { it.writeText(Srt.format(p.overlays)) }
            }
            say(EditorMessage.SrtSaved(f))
        }
    }

    fun importSrt(uri: Uri) {
        viewModelScope.launch {
            val items = withContext(Dispatchers.IO) { runCatching { getApplication<Application>().contentResolver.openInputStream(uri)?.use { Srt.parse(it.reader().readText()) } }.getOrNull() }
            if (items.isNullOrEmpty()) say(EditorMessage.ImportFailed) else { edit { it.copy(overlays = it.overlays + items) }; say(EditorMessage.SrtImported(items.size)) }
        }
    }

    /* --- export --- */

    fun startExport(opts: ExportOptions) {
        val p = _project.value ?: return
        if (_export.value is ExportState.Running) return
        if (_missing.value.isNotEmpty()) { say(EditorMessage.SourceMissing); return }
        val out = File(AppGraph.exportsDir, "${safeName(p.name)}_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())}.mp4")
        runner.start(p, opts, out) { st ->
            _export.value = st
            when (st) {
                is ExportState.Done -> say(EditorMessage.Exported(st.file))
                is ExportState.Failed -> say(EditorMessage.ExportFailed(st.message))
                else -> {}
            }
        }
    }

    fun cancelExport() { runner.cancel(); _export.value = ExportState.Idle }
    fun resetExport() { _export.value = ExportState.Idle }

    fun startShortsExport() {
        val p = _project.value ?: return
        if (_export.value is ExportState.Running || _missing.value.isNotEmpty()) return
        val lifted = p.overlays.map { if (it.kind == OverlayKind.CAPTION && it.y > 0.73f) it.copy(y = 0.73f) else it }
        val shortsProject = p.copy(aspect = AspectMode.TALL_9_16, overlays = lifted)
        val out = File(AppGraph.exportsDir, "${safeName(p.name)}_shorts_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())}.mp4")
        runner.start(shortsProject, ExportOptions(1080, ExportQuality.BALANCED), out) { st ->
            _export.value = st
            when (st) {
                is ExportState.Done -> say(EditorMessage.Exported(st.file))
                is ExportState.Failed -> say(EditorMessage.ExportFailed(st.message))
                else -> {}
            }
        }
    }

    fun createHighlightProject(nameSuffix: String, onOpen: (String) -> Unit) {
        val p = _project.value ?: return
        viewModelScope.launch {
            val h = withContext(Dispatchers.IO) {
                HighlightPlanner.buildHighlightProject(p, nameSuffix = nameSuffix)?.also { EditorRepository.save(it) }
            }
            if (h == null) say(EditorMessage.NothingToHighlight) else onOpen(h.id)
        }
    }

    fun generateOfflineCaptions(languageTag: String) {
        val p = _project.value ?: return
        if (_captionState.value is CaptionState.Running) return
        activeCaptioner?.cancel()
        val runnerCaptioner = OfflineCaptioner(getApplication())
        activeCaptioner = runnerCaptioner
        captionJob?.cancel()
        captionJob = viewModelScope.launch {
            _captionState.value = CaptionState.Running(0, 1)
            try {
                val generated = runnerCaptioner.generate(p, languageTag) { done, total ->
                    _captionState.value = CaptionState.Running(done, total.coerceAtLeast(1))
                }
                if (generated.isEmpty()) {
                    _captionState.value = CaptionState.Failed(CaptionFailure.NO_AUDIO)
                } else {
                    edit { cur -> cur.copy(overlays = cur.overlays + generated) }
                    _captionState.value = CaptionState.Done(generated.size)
                }
            } catch (_: kotlinx.coroutines.CancellationException) {
                _captionState.value = CaptionState.Idle
            } catch (e: CaptionException) {
                _captionState.value = CaptionState.Failed(e.reason)
            } catch (_: Exception) {
                _captionState.value = CaptionState.Failed(CaptionFailure.GENERIC)
            }
        }
    }

    fun cancelOfflineCaptions() {
        captionJob?.cancel(); captionJob = null
        activeCaptioner?.cancel(); activeCaptioner = null
        _captionState.value = CaptionState.Idle
    }

    override fun onCleared() {
        runner.cancel()
        captionJob?.cancel()
        activeCaptioner?.cancel()
        runCatching { recorder?.release() }
        // Make sure the very last edit is on disk even if the debounce window had not elapsed.
        _project.value?.let { p -> AppGraph.appScope.launch(Dispatchers.IO) { runCatching { EditorRepository.save(p) } } }
        super.onCleared()
    }

    private fun safeName(n: String) = n.replace(Regex("[^A-Za-z0-9._-]+"), "_").trim('_').ifEmpty { "project" }
}
