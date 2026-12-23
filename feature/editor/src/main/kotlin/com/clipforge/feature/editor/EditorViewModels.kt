package com.clipforge.feature.editor

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.util.UnstableApi
import com.clipforge.core.data.AppGraph
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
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

    init {
        refresh()
        viewModelScope.launch {
            AppGraph.dataRevision.drop(1).collect { refresh() }
        }
    }

    fun refresh() {
        viewModelScope.launch {
            _projects.value = withContext(Dispatchers.IO) { runCatching { EditorRepository.list() }.getOrDefault(emptyList()) }
        }
    }
    fun dismissFailure() { _failed.value = false }

    fun create(uris: List<Uri>, name: String, onDone: (String) -> Unit) {
        if (uris.isEmpty() || _busy.value) return
        _busy.value = true
        val revision = AppGraph.dataRevision.value
        viewModelScope.launch {
            val p = try {
                EditorRepository.createFromUris(getApplication(), uris, name, revision)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            _busy.value = false
            if (p == null) _failed.value = true else onDone(p.id)
        }
    }

    fun delete(id: String) {
        val revision = AppGraph.dataRevision.value
        viewModelScope.launch {
            withContext(Dispatchers.IO) { EditorRepository.delete(id, revision) }
            refresh()
        }
    }

    fun rename(id: String, name: String) {
        val revision = AppGraph.dataRevision.value
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                EditorRepository.load(id)?.let { EditorRepository.save(it.copy(name = name.ifBlank { it.name }), revision) }
            }
            refresh()
        }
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
    data object SaveFailed : EditorMessage
}

@OptIn(FlowPreview::class)
@UnstableApi
class EditorViewModel(app: Application, private val projectId: String) : AndroidViewModel(app) {
    private var history: History<Project>? = null
    private var lastKey: String? = null
    private var lastEditAt = 0L
    private var dataRevision = AppGraph.dataRevision.value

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
            loadFromDisk()
        }
        viewModelScope.launch {
            AppGraph.dataRevision.drop(1).collect {
                cancelActiveWork()
                loadFromDisk()
            }
        }
        // Autosave: any change is written (atomically) shortly after the user stops editing.
        viewModelScope.launch {
            _project.filterNotNull().map { it to dataRevision }.debounce(700).collect { (p, rev) ->
                if (!isCurrent(rev)) return@collect
                withContext(Dispatchers.IO) { runCatching { EditorRepository.save(p, rev) } }
            }
        }
    }

    private fun isCurrent(rev: Long) = rev == dataRevision && rev == AppGraph.dataRevision.value

    private suspend fun loadFromDisk() {
        val loaded = withContext(Dispatchers.IO) {
            AppGraph.withDataReadLock { AppGraph.dataRevision.value to runCatching { EditorRepository.load(projectId) }.getOrNull() }
        }
        val rev = loaded.first
        val p = loaded.second
        if (p != null) {
            val missing = withContext(Dispatchers.IO) { p.clips.filterNot { EditorRepository.isAvailable(getApplication(), it.uri) }.map { it.id }.toSet() }
            if (rev != AppGraph.dataRevision.value) return
            history = History(p)
            lastKey = null
            _loadFailed.value = false
            _missing.value = missing
            _project.value = p
            _canUndo.value = false
            _canRedo.value = false
            dataRevision = rev
        } else {
            if (rev != AppGraph.dataRevision.value) return
            history = null
            lastKey = null
            _project.value = null
            _missing.value = emptySet()
            _canUndo.value = false
            _canRedo.value = false
            _loadFailed.value = true
            dataRevision = rev
        }
    }

    private fun cancelActiveWork() {
        captionGeneration++
        runner.cancel()
        captionJob?.cancel(); captionJob = null
        activeCaptioner?.cancel(); activeCaptioner = null
        _export.value = ExportState.Idle
        _captionState.value = CaptionState.Idle
        discardVoiceover()
    }

    fun say(m: EditorMessage) { _message.value = m }
    fun consumeMessage() { _message.value = null }

    /** Applies an edit. Edits with the same [coalesceKey] within ~1.2 s (slider drags) become one undo step. */
    fun edit(coalesceKey: String? = null, transform: (Project) -> Project?): Boolean {
        // A background task started before a backup restore must not edit the newly restored project.
        if (dataRevision != AppGraph.dataRevision.value) return false
        val h = history ?: return false
        val next = transform(h.current) ?: return false
        val now = System.currentTimeMillis()
        if (coalesceKey != null && coalesceKey == lastKey && now - lastEditAt < 1200) h.replace(next) else h.push(next)
        lastKey = coalesceKey; lastEditAt = now
        publish()
        return true
    }

    fun undo() { if (dataRevision != AppGraph.dataRevision.value) return; history?.undo(); lastKey = null; publish() }
    fun redo() { if (dataRevision != AppGraph.dataRevision.value) return; history?.redo(); lastKey = null; publish() }

    private fun publish() {
        val h = history ?: return
        _project.value = h.current
        _canUndo.value = h.canUndo
        _canRedo.value = h.canRedo
    }

    fun rename(name: String) = edit { it.copy(name = name.ifBlank { it.name }) }

    fun addVideos(uris: List<Uri>) {
        val rev = dataRevision
        viewModelScope.launch {
            val clips = withContext(Dispatchers.IO) { uris.mapNotNull { u -> EditorRepository.keepAccess(getApplication(), u); EditorRepository.probeVideo(getApplication(), u) } }
            if (!isCurrent(rev)) return@launch
            if (clips.isEmpty()) say(EditorMessage.ImportFailed) else edit { TimelineOps.append(it, clips) }
        }
    }

    fun addMusic(uri: Uri) {
        val rev = dataRevision
        viewModelScope.launch {
            val info = withContext(Dispatchers.IO) { EditorRepository.keepAccess(getApplication(), uri); EditorRepository.probeAudio(getApplication(), uri) }
            if (!isCurrent(rev)) return@launch
            if (info == null) say(EditorMessage.AudioImportFailed)
            else edit { it.copy(audio = it.audio + AudioItem(kind = AudioKind.MUSIC, uri = uri.toString(), label = info.second, durationMs = info.first, volume = 0.6f)) }
        }
    }

    fun freezeAt(timelineMs: Long) {
        val p = _project.value ?: return
        val (i, off) = TimelineOps.locate(p, timelineMs) ?: return
        val clip = p.clips[i]
        if (clip.isImage) return
        if (TimelineOps.splitAt(p, timelineMs) == null) { say(EditorMessage.NothingToSplit); return }
        val rev = dataRevision
        viewModelScope.launch {
            val saved = withContext(Dispatchers.IO) {
                val r = MediaMetadataRetriever()
                var bmp: Bitmap? = null
                var f: File? = null
                try {
                    r.setDataSource(getApplication(), Uri.parse(clip.uri))
                    bmp = r.getFrameAtTime(TimelineOps.sourceMs(clip, off) * 1000, MediaMetadataRetriever.OPTION_CLOSEST) ?: return@withContext null
                    f = File(AppGraph.draftsMediaDir, "freeze_${newId()}.png")
                    f.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    Triple(f, bmp.width, bmp.height)
                } catch (e: Exception) {
                    f?.delete()
                    null
                } finally {
                    runCatching { bmp?.recycle() }
                    runCatching { r.release() }
                }
            }
            if (!isCurrent(rev)) { saved?.first?.delete(); return@launch }
            if (saved == null) { say(EditorMessage.FreezeFailed); return@launch }
            var applied = false
            edit { cur ->
                TimelineOps.insertFreeze(cur, timelineMs, Uri.fromFile(saved.first).toString(), saved.second, saved.third)?.also { applied = true }
            }
            if (!applied) {
                saved.first.delete()
                say(EditorMessage.FreezeFailed)
            }
        }
    }

    /* --- voiceover --- */

    fun startVoiceover(atTimelineMs: Long) {
        if (_recording.value) return
        if (ContextCompat.checkSelfPermission(getApplication(), Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            say(EditorMessage.VoiceFailed)
            return
        }
        var r: MediaRecorder? = null
        var f: File? = null
        try {
            f = File(AppGraph.draftsMediaDir, "voice_${newId()}.m4a")
            val rec = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(getApplication()) else @Suppress("DEPRECATION") MediaRecorder()
            r = rec
            rec.setAudioSource(MediaRecorder.AudioSource.MIC)
            rec.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            rec.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            rec.setAudioSamplingRate(44100); rec.setAudioEncodingBitRate(128_000)
            rec.setOutputFile(f.absolutePath)
            rec.prepare(); rec.start()
            recorder = rec; recordFile = f; recordStartMs = atTimelineMs
            r = null
            _recording.value = true
        } catch (e: Exception) {
            runCatching { r?.release() }
            f?.delete()
            recorder = null; recordFile = null
            _recording.value = false
            say(EditorMessage.VoiceFailed)
        }
    }

    fun stopVoiceover() {
        val r = recorder ?: return
        val f = recordFile ?: return
        recorder = null; recordFile = null; _recording.value = false
        val ok = try { r.stop(); true } catch (e: Exception) { false } finally { runCatching { r.release() } }
        if (!ok) { f.delete(); say(EditorMessage.VoiceFailed); return }
        val rev = dataRevision
        viewModelScope.launch {
            val info = withContext(Dispatchers.IO) { EditorRepository.probeAudio(getApplication(), Uri.fromFile(f)) }
            if (!isCurrent(rev)) { f.delete(); return@launch }
            if (info == null) { f.delete(); say(EditorMessage.VoiceFailed); return@launch }
            val applied = edit { it.copy(audio = it.audio + AudioItem(kind = AudioKind.VOICEOVER, uri = Uri.fromFile(f).toString(), label = f.name, durationMs = info.first, startMs = recordStartMs)) }
            if (!applied) { f.delete(); say(EditorMessage.SaveFailed) }
        }
    }

    private fun discardVoiceover() {
        val r = recorder
        recorder = null; _recording.value = false
        r?.let { rec -> runCatching { rec.stop() }; runCatching { rec.release() } }
        recordFile?.delete()
        recordFile = null
    }

    /* --- captions --- */

    fun exportSrt() {
        val p = _project.value ?: return
        val rev = dataRevision
        viewModelScope.launch {
            val f = withContext(Dispatchers.IO) {
                var out = File(AppGraph.exportsDir, "${safeName(p.name)}.srt")
                var n = 2
                while (out.exists()) out = File(AppGraph.exportsDir, "${safeName(p.name)}_$n.srt").also { n++ }
                out.writeText(Srt.format(p.overlays))
                out
            }
            if (isCurrent(rev)) say(EditorMessage.SrtSaved(f))
        }
    }

    fun importSrt(uri: Uri) {
        val rev = dataRevision
        viewModelScope.launch {
            val items = withContext(Dispatchers.IO) { runCatching { getApplication<Application>().contentResolver.openInputStream(uri)?.use { Srt.parse(it.reader().readText()) } }.getOrNull() }
            if (!isCurrent(rev)) return@launch
            if (items.isNullOrEmpty()) say(EditorMessage.ImportFailed) else { edit { it.copy(overlays = it.overlays + items) }; say(EditorMessage.SrtImported(items.size)) }
        }
    }

    /* --- export --- */

    fun startExport(opts: ExportOptions) {
        val p = _project.value ?: return
        if (_export.value is ExportState.Running) return
        if (_missing.value.isNotEmpty() || p.clips.isEmpty()) { say(EditorMessage.SourceMissing); return }
        val out = outputFile("")
        val rev = dataRevision
        runner.start(p, opts, out) { st ->
            if (!isCurrent(rev)) return@start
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
        if (_missing.value.isNotEmpty() || p.clips.isEmpty()) { say(EditorMessage.SourceMissing); return }
        if (_export.value is ExportState.Running) return
        val lifted = p.overlays.map { if (it.kind == OverlayKind.CAPTION && it.y > 0.73f) it.copy(y = 0.73f) else it }
        val shortsProject = p.copy(aspect = AspectMode.TALL_9_16, overlays = lifted)
        val out = outputFile("_shorts")
        val rev = dataRevision
        runner.start(shortsProject, ExportOptions(1080, ExportQuality.BALANCED), out) { st ->
            if (!isCurrent(rev)) return@start
            _export.value = st
            when (st) {
                is ExportState.Done -> say(EditorMessage.Exported(st.file))
                is ExportState.Failed -> say(EditorMessage.ExportFailed(st.message))
                else -> {}
            }
        }
    }

    private fun outputFile(suffix: String): File {
        val base = safeName(_project.value?.name ?: "project")
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
        var f = File(AppGraph.exportsDir, "${base}${suffix}_${stamp}.mp4")
        var n = 2
        while (f.exists()) f = File(AppGraph.exportsDir, "${base}${suffix}_${stamp}_${n++}_${newId().take(4)}.mp4")
        return f
    }

    fun createHighlightProject(nameSuffix: String, onOpen: (String) -> Unit) {
        val p = _project.value ?: return
        val rev = dataRevision
        viewModelScope.launch {
            val h = withContext(Dispatchers.IO) {
                HighlightPlanner.buildHighlightProject(p, nameSuffix = nameSuffix)?.takeIf { EditorRepository.save(it, rev) }
            }
            if (!isCurrent(rev)) return@launch
            if (h == null) say(EditorMessage.SaveFailed) else onOpen(h.id)
        }
    }

    private var captionGeneration = 0L

    fun generateOfflineCaptions(languageTag: String) {
        val p = _project.value ?: return
        if (_captionState.value is CaptionState.Running) return
        activeCaptioner?.cancel()
        val runnerCaptioner = OfflineCaptioner(getApplication())
        activeCaptioner = runnerCaptioner
        captionJob?.cancel()
        val gen = ++captionGeneration
        val rev = dataRevision
        captionJob = viewModelScope.launch {
            _captionState.value = CaptionState.Running(0, 1)
            try {
                val generated = runnerCaptioner.generate(p, languageTag) { done, total ->
                    if (gen == captionGeneration && isCurrent(rev)) {
                        _captionState.value = CaptionState.Running(done, total.coerceAtLeast(1))
                    }
                }
                if (gen != captionGeneration || !isCurrent(rev)) return@launch
                if (generated.isEmpty()) {
                    _captionState.value = CaptionState.Failed(CaptionFailure.NO_AUDIO)
                } else {
                    var added = 0
                    edit { cur ->
                        val existing = cur.overlays.filter { it.kind == OverlayKind.CAPTION }
                        val fresh = generated.filter { g ->
                            existing.none { e -> e.text == g.text && kotlin.math.abs(e.startMs - g.startMs) < 150L }
                        }
                        added = fresh.size
                        if (fresh.isEmpty()) null else cur.copy(overlays = cur.overlays + fresh)
                    }
                    _captionState.value = CaptionState.Done(added)
                }
            } catch (_: CancellationException) {
                if (gen == captionGeneration) _captionState.value = CaptionState.Idle
            } catch (e: CaptionException) {
                if (gen == captionGeneration) _captionState.value = CaptionState.Failed(e.reason)
            } catch (_: Exception) {
                if (gen == captionGeneration) _captionState.value = CaptionState.Failed(CaptionFailure.GENERIC)
            } finally {
                if (activeCaptioner === runnerCaptioner) activeCaptioner = null
            }
        }
    }

    fun cancelOfflineCaptions() {
        captionGeneration++
        captionJob?.cancel(); captionJob = null
        activeCaptioner?.cancel(); activeCaptioner = null
        _captionState.value = CaptionState.Idle
    }

    override fun onCleared() {
        cancelActiveWork()
        captionJob?.cancel()
        // Make sure the very last edit is on disk even if the debounce window had not elapsed, unless restored over.
        val rev = dataRevision
        if (rev == AppGraph.dataRevision.value) {
            _project.value?.let { p -> AppGraph.appScope.launch(Dispatchers.IO) { runCatching { EditorRepository.save(p, rev) } } }
        }
        super.onCleared()
    }

    private fun safeName(n: String) = n.replace(Regex("[^A-Za-z0-9._-]+"), "_").trim('_').ifEmpty { "project" }
}
