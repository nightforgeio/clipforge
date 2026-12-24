package com.clipforge.feature.creator

import com.clipforge.core.ui.R
import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.clipforge.core.data.AppGraph
import com.clipforge.core.data.formatBytes
import com.clipforge.core.ui.*
import com.clipforge.feature.editor.AspectMode
import com.clipforge.feature.editor.History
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

private enum class CreatorTool(val title: Int, val desc: Int, val icon: ImageVector) {
    THUMBNAIL(R.string.ct_thumbnail, R.string.ct_thumbnail_desc, Icons.Rounded.Image),
    BANNER(R.string.ct_banner, R.string.ct_banner_desc, Icons.Rounded.Panorama),
    LOGO(R.string.ct_logo, R.string.ct_logo_desc, Icons.Rounded.Brush),
    INTRO(R.string.ct_intro, R.string.ct_intro_desc, Icons.Rounded.Movie),
    TELEPROMPTER(R.string.ct_teleprompter, R.string.ct_teleprompter_desc, Icons.Rounded.Subject),
    NOTES(R.string.ct_notes, R.string.ct_notes_desc, Icons.Rounded.Lightbulb),
    SCRIPTS(R.string.ct_scripts, R.string.ct_scripts_desc, Icons.Rounded.Description),
    TITLES(R.string.ct_titles, R.string.ct_titles_desc, Icons.Rounded.Tag),
    CHECKLIST(R.string.ct_checklist, R.string.ct_checklist_desc, Icons.Rounded.Checklist),
    CALENDAR(R.string.ct_calendar, R.string.ct_calendar_desc, Icons.Rounded.CalendarMonth),
    SAFE(R.string.ct_safe, R.string.ct_safe_desc, Icons.Rounded.Crop169),
}

/** Create tab. Sub-screens are plain state (no extra NavHost) so Back returns to this grid. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CreatorHub(snackbar: SnackbarHostState, onOpenProject: (String) -> Unit, initialVideoTool: String? = null, onConsumeInitialTool: () -> Unit = {}, vm: CreatorViewModel = viewModel()) {
    var screen by rememberSaveable { mutableStateOf("hub") }
    var arg by rememberSaveable { mutableStateOf("") }
    var designKind by rememberSaveable { mutableStateOf(DesignKind.THUMBNAIL.name) }
    var videoToolSeed by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(initialVideoTool) {
        if (!initialVideoTool.isNullOrBlank()) {
            screen = "VIDEO_TOOLS"
            videoToolSeed = initialVideoTool
            onConsumeInitialTool()
        }
    }
    BackHandler(enabled = screen != "hub") {
        screen = if (screen.startsWith("design:")) "tool:$designKind" else "hub"
        if (screen == "hub") arg = ""
    }
    when {
        screen == "VIDEO_TOOLS" -> VideoToolsHub(videoToolSeed, snackbar, onOpenProject, onBack = { screen = "hub"; videoToolSeed = null })
        screen == "hub" -> Column(Modifier.verticalScroll(rememberScrollState()).padding(12.dp)) {
            Text(stringResource(R.string.ct_intro_line), Modifier.padding(4.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            CfCard(Modifier.fillMaxWidth().padding(bottom = 12.dp), onClick = { videoToolSeed = null; screen = "VIDEO_TOOLS" }) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.MovieCreation, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(34.dp))
                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                        Text(stringResource(R.string.vt_studio_title), style = MaterialTheme.typography.titleMedium)
                        Text(stringResource(R.string.vt_studio_desc), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Icon(Icons.AutoMirrored.Rounded.ArrowForward, null)
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp), maxItemsInEachRow = 2) {
                CreatorTool.entries.forEach { t ->
                    CfCard(Modifier.weight(1f).defaultMinSize(minHeight = 132.dp), onClick = {
                        screen = when (t) { CreatorTool.THUMBNAIL, CreatorTool.BANNER, CreatorTool.LOGO -> "tool:${t.name}"; else -> t.name }
                    }) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(t.icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(30.dp))
                            Text(stringResource(t.title), style = MaterialTheme.typography.titleMedium)
                            Text(stringResource(t.desc), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
        screen.startsWith("tool:") -> {
            val kind = DesignKind.valueOf(screen.removePrefix("tool:"))
            DesignListScreen(kind, vm, onBack = { screen = "hub" }, onOpen = { id -> arg = id; designKind = kind.name; screen = "design:$id" })
        }
        screen.startsWith("design:") -> DesignEditorScreen(screen.removePrefix("design:"), snackbar, onBack = { screen = "tool:$designKind" })
        screen == CreatorTool.INTRO.name -> IntroScreen(vm, onBack = { screen = "hub" }, onOpenProject = onOpenProject)
        screen == CreatorTool.SAFE.name -> SafeAreaScreen(onBack = { screen = "hub" })
        screen == CreatorTool.NOTES.name -> NotesScreen(vm, onBack = { screen = "hub" })
        screen == CreatorTool.SCRIPTS.name -> ScriptsScreen(vm, onBack = { screen = "hub" }, onTeleprompter = { id -> arg = id; screen = "prompter" })
        screen == CreatorTool.TELEPROMPTER.name -> TeleprompterPicker(vm, onBack = { screen = "hub" }, onRun = { id -> arg = id; screen = "prompter" })
        screen == "prompter" -> TeleprompterScreen(arg, onBack = { screen = CreatorTool.TELEPROMPTER.name })
        screen == CreatorTool.TITLES.name -> TitlesScreen(snackbar, onBack = { screen = "hub" })
        screen == CreatorTool.CHECKLIST.name -> ChecklistScreen(vm, onBack = { screen = "hub" })
        screen == CreatorTool.CALENDAR.name -> CalendarScreen(vm, snackbar, onBack = { screen = "hub" })
    }
}

@Composable
internal fun SubHeader(title: String, onBack: () -> Unit, actions: @Composable RowScope.() -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.action_back)) }
        Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f), maxLines = 1)
        actions()
    }
}

/* ============================== designs ============================== */

private val TEMPLATE_NAMES = mapOf(
    DesignTemplates.Id.BOLD_TITLE to R.string.tpl_bold, DesignTemplates.Id.SPLIT to R.string.tpl_split, DesignTemplates.Id.REACTION to R.string.tpl_reaction,
    DesignTemplates.Id.MINIMAL to R.string.tpl_minimal, DesignTemplates.Id.GAMING to R.string.tpl_gaming, DesignTemplates.Id.BANNER_GRADIENT to R.string.tpl_banner_gradient,
    DesignTemplates.Id.BANNER_MINIMAL to R.string.tpl_banner_minimal, DesignTemplates.Id.LOGO_CIRCLE to R.string.tpl_logo_circle, DesignTemplates.Id.LOGO_SQUARE to R.string.tpl_logo_square,
    DesignTemplates.Id.SHORTS_BOLD to R.string.tpl_shorts,
)

@Composable
private fun DesignListScreen(kind: DesignKind, vm: CreatorViewModel, onBack: () -> Unit, onOpen: (String) -> Unit) {
    val designs by vm.designs.collectAsStateWithLifecycle()
    var deleting by remember { mutableStateOf<Design?>(null) }
    var currentKind by remember { mutableStateOf(kind) }
    val scope = rememberCoroutineScope()
    val sampleTitle = stringResource(R.string.design_sample_title)
    val sampleSub = stringResource(R.string.design_sample_subtitle)
    val newName = stringResource(R.string.design_new_name)
    LaunchedEffect(Unit) { vm.refresh() }
    Column(Modifier.verticalScroll(rememberScrollState())) {
        SubHeader(stringResource(when (kind) { DesignKind.THUMBNAIL, DesignKind.SHORTS_COVER -> R.string.ct_thumbnail; DesignKind.BANNER -> R.string.ct_banner; DesignKind.LOGO -> R.string.ct_logo }), onBack)
        if (kind == DesignKind.THUMBNAIL) ChoiceChips(
            options = listOf(DesignKind.THUMBNAIL to stringResource(R.string.design_kind_wide), DesignKind.SHORTS_COVER to stringResource(R.string.design_kind_tall)),
            selected = currentKind, onSelect = { currentKind = it },
        )
        SectionHeader(stringResource(R.string.design_templates))
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(DesignTemplates.forKind(currentKind)) { id ->
                val sample = remember(id) { DesignTemplates.build(id, "", sampleTitle, sampleSub) }
                val bmp by produceState<Bitmap?>(null, id) { value = withContext(Dispatchers.Default) { DesignRenderer.render(sample, 360) { _, _ -> null } } }
                Column(Modifier.width(180.dp).clip(RoundedCornerShape(12.dp)).clickable {
                    val d = DesignTemplates.build(id, newName, sampleTitle, sampleSub)
                    // Wait for persistence before opening so the editor's one-shot disk read cannot race the write.
                    scope.launch { vm.saveDesign(d).join(); onOpen(d.id) }
                }.background(MaterialTheme.colorScheme.surfaceContainer).padding(8.dp)) {
                    bmp?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxWidth().aspectRatio(sample.width.toFloat() / sample.height).clip(RoundedCornerShape(8.dp))) }
                    Text(stringResource(TEMPLATE_NAMES.getValue(id)), Modifier.padding(top = 6.dp), style = MaterialTheme.typography.labelLarge)
                }
            }
        }
        val mine = designs.filter { it.kind == currentKind }
        SectionHeader(stringResource(R.string.design_mine))
        if (mine.isEmpty()) Text(stringResource(R.string.design_none_yet), Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        mine.forEach { d ->
            CfCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp), onClick = { onOpen(d.id) }) {
                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(d.name, style = MaterialTheme.typography.titleMedium)
                        Text("${d.width}×${d.height} · ${d.layers.size} ${stringResource(R.string.design_layers)}", style = MaterialTheme.typography.bodySmall)
                    }
                    IconButton(onClick = { deleting = d }, modifier = Modifier.size(48.dp)) { Icon(Icons.Rounded.Delete, stringResource(R.string.action_delete)) }
                }
            }
        }
    }
    deleting?.let { d -> ConfirmDialog(stringResource(R.string.design_delete_title), stringResource(R.string.design_delete_message, d.name), stringResource(R.string.action_delete), { vm.deleteDesign(d.id); deleting = null }, { deleting = null }) }
}

class DesignEditorViewModel(app: Application, private val id: String) : AndroidViewModel(app) {
    private var history: History<Design>? = null
    private var lastKey: String? = null
    private var lastAt = 0L
    private val _design = MutableStateFlow<Design?>(null)
    val design: StateFlow<Design?> = _design.asStateFlow()
    private val _selected = MutableStateFlow<String?>(null)
    val selected: StateFlow<String?> = _selected.asStateFlow()
    private val _undo = MutableStateFlow(false)
    val canUndo: StateFlow<Boolean> = _undo.asStateFlow()
    private val _redo = MutableStateFlow(false)
    val canRedo: StateFlow<Boolean> = _redo.asStateFlow()
    private val _loadFailed = MutableStateFlow(false)
    val loadFailed: StateFlow<Boolean> = _loadFailed.asStateFlow()
    private var dataRevision = AppGraph.dataRevision.value
    private var exportJob: Job? = null

    @OptIn(FlowPreview::class)
    private fun autosave() = viewModelScope.launch {
        _design.filterNotNull().map { it to dataRevision }.debounce(700).collect { (d, rev) ->
            if (rev != dataRevision || rev != AppGraph.dataRevision.value) return@collect
            withContext(Dispatchers.IO) {
                runCatching {
                    AppGraph.withDataWrite(rev) {
                        CreatorStores.designs.write(d.id, d.copy(updatedAt = System.currentTimeMillis()))
                        true
                    }
                }
            }
        }
    }

    private suspend fun loadFromDisk() {
        val (rev, d) = withContext(Dispatchers.IO) {
            AppGraph.withDataReadLock {
                AppGraph.dataRevision.value to runCatching { CreatorStores.designs.read(id) }.getOrNull()
            }
        }
        if (rev != AppGraph.dataRevision.value) return
        if (d == null) {
            history = null
            _design.value = null
            _loadFailed.value = true
        } else {
            history = History(d)
            _loadFailed.value = false
            _design.value = d
        }
        dataRevision = rev
        _undo.value = false
        _redo.value = false
    }

    init {
        viewModelScope.launch { loadFromDisk() }
        viewModelScope.launch {
            AppGraph.dataRevision.drop(1).collect {
                exportJob?.cancel(); exportJob = null
                loadFromDisk()
            }
        }
        autosave()
    }

    fun select(layerId: String?) { _selected.value = layerId }
    fun edit(key: String? = null, f: (Design) -> Design) {
        if (dataRevision != AppGraph.dataRevision.value) return
        val h = history ?: return
        val n = f(h.current)
        val now = System.currentTimeMillis()
        if (key != null && key == lastKey && now - lastAt < 1200) h.replace(n) else h.push(n)
        lastKey = key; lastAt = now; publish()
    }
    fun undo() { if (dataRevision != AppGraph.dataRevision.value) return; history?.undo(); lastKey = null; publish() }
    fun redo() { if (dataRevision != AppGraph.dataRevision.value) return; history?.redo(); lastKey = null; publish() }
    private fun publish() { val h = history ?: return; _design.value = h.current; _undo.value = h.canUndo; _redo.value = h.canRedo }

    fun exportPng(onDone: (File?) -> Unit) {
        val d = _design.value ?: return
        val rev = dataRevision
        if (rev != AppGraph.dataRevision.value) return
        exportJob?.cancel()
        exportJob = viewModelScope.launch {
            val f = withContext(Dispatchers.IO) {
                try {
                    val bmp = DesignRenderer.render(d, d.width) { u, px -> DesignRenderer.loadBitmap(getApplication(), u, px) }
                    val safe = d.name.replace(Regex("[^A-Za-z0-9._-]+"), "_").trim('_').ifEmpty { "design" }
                    val stamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
                    var out = File(AppGraph.designsDir, "${safe}_${stamp}.png")
                    var n = 2
                    while (out.exists()) out = File(AppGraph.designsDir, "${safe}_${stamp}_${n++}.png")
                    out.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    out
                } catch (e: Exception) { null }
            }
            if (rev == dataRevision && rev == AppGraph.dataRevision.value) onDone(f) else f?.delete()
        }
    }

    override fun onCleared() {
        val rev = dataRevision
        // Only flush when the loaded design still belongs to the current data revision (not mid-restore).
        if (rev == AppGraph.dataRevision.value) {
            _design.value?.let { d -> AppGraph.appScope.launch(Dispatchers.IO) { runCatching { AppGraph.withDataWrite(rev) { CreatorStores.designs.write(d.id, d.copy(updatedAt = System.currentTimeMillis())) } } } }
        }
        super.onCleared()
    }
}

private val SWATCHES = listOf(0xFFFFFFFF, 0xFF000000, 0xFFFFEB3B, 0xFFFF5252, 0xFFFF7A2F, 0xFF69F0AE, 0xFF40C4FF, 0xFF5B3EE6, 0xFFE91E63, 0xFF9E9E9E).map { it.toInt() }
private val BACKGROUNDS = listOf(
    0xFF1B1B21 to 0xFF1B1B21, 0xFFFFFFFF to 0xFFEEEEEE, 0xFF1A237E to 0xFF000000, 0xFF5B3EE6 to 0xFFFF7A2F,
    0xFFE91E63 to 0xFF6A1B9A, 0xFF00BFA5 to 0xFF004D40, 0xFFFFEB3B to 0xFFFF6F00, 0xFF12002B to 0xFF004D5E,
).map { it.first.toInt() to it.second.toInt() }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DesignEditorScreen(id: String, snackbar: SnackbarHostState, onBack: () -> Unit) {
    val context = LocalContext.current
    val vm: DesignEditorViewModel = viewModel(key = "design-$id", factory = viewModelFactory { initializer { DesignEditorViewModel(context.applicationContext as Application, id) } })
    val design by vm.design.collectAsStateWithLifecycle()
    val loadFailed by vm.loadFailed.collectAsStateWithLifecycle()
    val selectedId by vm.selected.collectAsStateWithLifecycle()
    val canUndo by vm.canUndo.collectAsStateWithLifecycle()
    val canRedo by vm.canRedo.collectAsStateWithLifecycle()
    val d = design
    val scope = rememberCoroutineScope()
    var showSafe by remember { mutableStateOf(true) }
    var addingText by remember { mutableStateOf(false) }
    var editingText by remember { mutableStateOf(false) }
    val cache = remember { android.util.LruCache<String, Bitmap>(16) }
    val loader: (String, Int) -> Bitmap? = remember {
        { u, px ->
            val key = "$u@$px"
            cache.get(key) ?: DesignRenderer.loadBitmap(context, u, px)?.also { cache.put(key, it) }
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u: Uri? ->
        if (u != null) {
            try { context.contentResolver.takePersistableUriPermission(u, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
            val l = Layer(type = LayerType.IMAGE, uri = u.toString(), w = 0.4f, h = 0.6f)
            vm.edit { DesignOps.add(it, l) }; vm.select(l.id)
        }
    }
    val savedText = stringResource(R.string.design_saved_library)
    val failedText = stringResource(R.string.design_export_failed)

    if (d == null) {
        if (loadFailed) Column {
            SubHeader(stringResource(R.string.ct_thumbnail), onBack)
            Text(stringResource(R.string.design_load_failed), Modifier.padding(16.dp), style = MaterialTheme.typography.bodyLarge)
        } else Box(Modifier.fillMaxWidth().height(200.dp), Alignment.Center) { CircularProgressIndicator() }
        return
    }
    val bmp by produceState<Bitmap?>(null, d) { value = withContext(Dispatchers.Default) { DesignRenderer.render(d, 1000, loader) } }
    val sel = d.layers.firstOrNull { it.id == selectedId }
    var box by remember { mutableStateOf(IntSize.Zero) }
    val dRef by rememberUpdatedState(d)
    val selRef by rememberUpdatedState(sel)

    Column(Modifier.verticalScroll(rememberScrollState())) {
        SubHeader(d.name, onBack) {
            IconButton(onClick = vm::undo, enabled = canUndo, modifier = Modifier.size(48.dp)) { Icon(Icons.AutoMirrored.Rounded.Undo, stringResource(R.string.editor_undo)) }
            IconButton(onClick = vm::redo, enabled = canRedo, modifier = Modifier.size(48.dp)) { Icon(Icons.AutoMirrored.Rounded.Redo, stringResource(R.string.editor_redo)) }
        }
        Box(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp).aspectRatio(d.width.toFloat() / d.height).clip(RoundedCornerShape(8.dp)).background(Color.DarkGray)
                .onSizeChanged { box = it }
                .pointerInput(Unit) { detectTapGestures { o -> vm.select(DesignOps.topmostAt(dRef, o.x / box.width, o.y / box.height)?.id) } }
                .pointerInput(Unit) {
                    detectDragGestures(
                        onDragStart = { o -> vm.select(DesignOps.topmostAt(dRef, o.x / box.width, o.y / box.height)?.id) },
                        onDrag = { change, drag ->
                            change.consume()
                            val s = selRef ?: return@detectDragGestures
                            vm.edit("move:${s.id}") { dd -> DesignOps.update(dd, s.id) { it.copy(cx = (it.cx + drag.x / box.width).coerceIn(0f, 1f), cy = (it.cy + drag.y / box.height).coerceIn(0f, 1f)) } }
                        },
                    )
                },
        ) {
            bmp?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize()) }
            if (showSafe) SafeAreaOverlay(SafeAreas.forDesign(d.kind), Modifier.fillMaxSize())
            sel?.let { s ->
                Canvas(Modifier.fillMaxSize()) {
                    val cx = s.cx * size.width; val cy = s.cy * size.height
                    drawCircle(Color(0xFF40C4FF), 10f, Offset(cx, cy))
                }
            }
        }
        Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.design_show_safe), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            Switch(showSafe, { showSafe = it })
        }
        FlowRow(Modifier.padding(horizontal = 8.dp)) {
            DesignTool(Icons.Rounded.TextFields, stringResource(R.string.editor_add_text)) { addingText = true }
            DesignTool(Icons.Rounded.Crop32, stringResource(R.string.design_rect)) { val l = Layer(type = LayerType.RECT, w = 0.3f, h = 0.2f, color = 0xFFFF7A2F.toInt(), corner = 0.1f); vm.edit { DesignOps.add(it, l) }; vm.select(l.id) }
            DesignTool(Icons.Rounded.Circle, stringResource(R.string.design_oval)) { val l = Layer(type = LayerType.OVAL, w = 0.25f, h = 0.4f, color = 0xFF5B3EE6.toInt()); vm.edit { DesignOps.add(it, l) }; vm.select(l.id) }
            DesignTool(Icons.Rounded.EmojiEmotions, stringResource(R.string.design_emoji)) { val l = Layer(type = LayerType.EMOJI, text = listOf("🔥", "😱", "💯", "🚀", "😂", "👀").random(), size = 0.3f); vm.edit { DesignOps.add(it, l) }; vm.select(l.id) }
            DesignTool(Icons.Rounded.Image, stringResource(R.string.design_image)) { picker.launch(arrayOf("image/*")) }
            DesignTool(Icons.Rounded.IosShare, stringResource(R.string.design_export)) {
                vm.exportPng { f -> scope.launch { snackbar.showSnackbar(if (f != null) "$savedText ${f.name} (${formatBytes(f.length())})" else failedText) } }
            }
        }
        SectionHeader(stringResource(R.string.design_background))
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(BACKGROUNDS) { (top, bottom) ->
                Box(Modifier.size(48.dp).clip(CircleShape).background(Brush.verticalGradient(listOf(Color(top), Color(bottom)))).border(1.dp, MaterialTheme.colorScheme.outline, CircleShape)
                    .clickable { vm.edit { it.copy(bgTop = top, bgBottom = bottom) } })
            }
        }
        if (sel != null) LayerPanel(sel, vm, onEditText = { editingText = true })
        else Text(stringResource(R.string.design_select_hint), Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(24.dp))
    }
    if (addingText) com.clipforge.feature.editor.TextInputDialog(stringResource(R.string.editor_add_text), "", stringResource(R.string.action_ok), { t ->
        val l = Layer(type = LayerType.TEXT, text = t, size = 0.14f, strokeWidth = 0.1f); vm.edit { DesignOps.add(it, l) }; vm.select(l.id); addingText = false
    }, { addingText = false })
    if (editingText && sel != null) com.clipforge.feature.editor.TextInputDialog(stringResource(R.string.editor_edit_caption), sel.text, stringResource(R.string.action_ok), { t ->
        vm.edit { DesignOps.update(it, sel.id) { l -> l.copy(text = t) } }; editingText = false
    }, { editingText = false })
}

@Composable
private fun DesignTool(icon: ImageVector, label: String, onClick: () -> Unit) {
    Column(Modifier.width(76.dp).heightIn(min = 64.dp).clickable(onClick = onClick).padding(4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(26.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 2, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

@Composable
private fun LayerPanel(l: Layer, vm: DesignEditorViewModel, onEditText: () -> Unit) {
    fun change(f: (Layer) -> Layer) = vm.edit("layer:${l.id}") { DesignOps.update(it, l.id, f) }
    SectionHeader(stringResource(R.string.design_selected))
    Row(Modifier.padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        if (l.type == LayerType.TEXT || l.type == LayerType.EMOJI) TextButton(onClick = onEditText, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.design_edit_text)) }
        TextButton(onClick = { vm.edit { DesignOps.toFront(it, l.id) } }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.design_front)) }
        TextButton(onClick = { vm.edit { DesignOps.toBack(it, l.id) } }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.design_back)) }
        TextButton(onClick = { vm.edit { DesignOps.duplicate(it, l.id) } }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.editor_duplicate)) }
        TextButton(onClick = { vm.edit { DesignOps.remove(it, l.id) }; vm.select(null) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.action_delete)) }
    }
    when (l.type) {
        LayerType.TEXT -> {
            SettingSlider(stringResource(R.string.editor_size), "${(l.size * 100).toInt()}", l.size, 0.03f..0.4f, { v -> change { it.copy(size = v) } })
            SettingSlider(stringResource(R.string.design_outline), "${(l.strokeWidth * 100).toInt()}", l.strokeWidth, 0f..0.3f, { v -> change { it.copy(strokeWidth = v) } })
        }
        LayerType.EMOJI -> SettingSlider(stringResource(R.string.editor_size), "${(l.size * 100).toInt()}", l.size, 0.05f..0.8f, { v -> change { it.copy(size = v) } })
        else -> {
            SettingSlider(stringResource(R.string.design_width), "${(l.w * 100).toInt()}%", l.w, 0.02f..1f, { v -> change { it.copy(w = v) } })
            SettingSlider(stringResource(R.string.design_height), "${(l.h * 100).toInt()}%", l.h, 0.02f..1f, { v -> change { it.copy(h = v) } })
            if (l.type == LayerType.RECT) SettingSlider(stringResource(R.string.design_corner), "${(l.corner * 100).toInt()}", l.corner, 0f..0.5f, { v -> change { it.copy(corner = v) } })
        }
    }
    SettingSlider(stringResource(R.string.design_rotation), "${l.rotation.toInt()}°", l.rotation, -180f..180f, { v -> change { it.copy(rotation = v) } })
    SettingSlider(stringResource(R.string.design_opacity), "${(l.alpha * 100).toInt()}%", l.alpha, 0.1f..1f, { v -> change { it.copy(alpha = v) } })
    if (l.type != LayerType.IMAGE && l.type != LayerType.EMOJI) Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        SWATCHES.forEach { c -> Box(Modifier.size(44.dp).clip(CircleShape).background(Color(c)).border(1.dp, MaterialTheme.colorScheme.outline, CircleShape).clickable { change { it.copy(color = c) } }) }
    }
}

@Composable
internal fun SafeAreaOverlay(zones: List<Zone>, modifier: Modifier = Modifier) {
    val colors = listOf(Color(0x66FF1744), Color(0x66FFEA00), Color(0x6600E5FF), Color(0x66E040FB))
    Canvas(modifier) {
        zones.forEachIndexed { i, z ->
            val tl = Offset(z.left * size.width, z.top * size.height)
            val sz = Size((z.right - z.left) * size.width, (z.bottom - z.top) * size.height)
            val isFrame = z.label == "title-safe" || z.label == "all-devices" || z.label == "desktop" || z.label == "circle-safe"
            if (isFrame) drawRect(colors[i % colors.size].copy(alpha = 1f), tl, sz, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 3f, pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(16f, 10f))))
            else drawRect(colors[i % colors.size], tl, sz)
        }
    }
}

/* ============================== safe-area preview ============================== */

private val ZONE_NAMES = mapOf(
    "timestamp" to R.string.zone_timestamp, "title-safe" to R.string.zone_title_safe, "all-devices" to R.string.zone_all_devices, "desktop" to R.string.zone_desktop,
    "circle-safe" to R.string.zone_circle, "caption" to R.string.zone_caption, "buttons" to R.string.zone_buttons, "top-bar" to R.string.zone_top_bar, "controls" to R.string.zone_controls,
)

@Composable
private fun SafeAreaScreen(onBack: () -> Unit) {
    var mode by rememberSaveable { mutableStateOf("thumb") }
    val (ratio, zones) = when (mode) {
        "thumb" -> 16f / 9f to (SafeAreas.thumbnail() + SafeAreas.titleSafe())
        "banner" -> 16f / 9f to SafeAreas.forDesign(DesignKind.BANNER)
        "wide" -> 16f / 9f to (SafeAreas.wide() + SafeAreas.titleSafe())
        "shorts" -> 9f / 16f to SafeAreas.shorts()
        else -> 1f to SafeAreas.square()
    }
    Column(Modifier.verticalScroll(rememberScrollState())) {
        SubHeader(stringResource(R.string.ct_safe), onBack)
        ChoiceChips(
            options = listOf("thumb" to stringResource(R.string.safe_thumb), "banner" to stringResource(R.string.safe_banner), "wide" to "16:9", "shorts" to "9:16", "square" to "1:1"),
            selected = mode, onSelect = { mode = it },
        )
        Box(Modifier.fillMaxWidth().padding(16.dp), Alignment.Center) {
            Box(Modifier.then(if (ratio < 1f) Modifier.height(380.dp) else Modifier.fillMaxWidth()).aspectRatio(ratio).background(Color(0xFF263238))) {
                SafeAreaOverlay(zones, Modifier.fillMaxSize())
            }
        }
        zones.map { it.label }.distinct().forEach { key ->
            Text("• " + stringResource(ZONE_NAMES.getValue(key)), Modifier.padding(horizontal = 20.dp, vertical = 3.dp), style = MaterialTheme.typography.bodyMedium)
        }
        Text(stringResource(R.string.safe_note), Modifier.padding(16.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/* ============================== intro / outro ============================== */

@Composable
private fun IntroScreen(vm: CreatorViewModel, onBack: () -> Unit, onOpenProject: (String) -> Unit) {
    val projects by vm.projects.collectAsStateWithLifecycle()
    var title by rememberSaveable { mutableStateOf("") }
    var sub by rememberSaveable { mutableStateOf("") }
    var style by rememberSaveable { mutableStateOf(0) }
    var aspect by rememberSaveable { mutableStateOf(AspectMode.WIDE_16_9) }
    var seconds by rememberSaveable { mutableStateOf(4f) }
    var target by rememberSaveable { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val kind = when (aspect) { AspectMode.TALL_9_16 -> DesignKind.SHORTS_COVER; AspectMode.SQUARE_1_1 -> DesignKind.LOGO; else -> DesignKind.THUMBNAIL }
    val defTitle = stringResource(R.string.intro_default_title)
    val design = remember(title, sub, style, kind) { introDesign(style, kind, title.ifBlank { defTitle }, sub) }
    val preview by produceState<Bitmap?>(null, design) { value = withContext(Dispatchers.Default) { DesignRenderer.render(design, 700) { _, _ -> null } } }
    LaunchedEffect(Unit) { vm.refresh() }

    fun go(outro: Boolean, newProject: Boolean) {
        busy = true; failed = false
        vm.buildIntro(design, seconds.toInt(), aspect, if (newProject) null else projects.firstOrNull { it.id == target }, outro) { id -> busy = false; if (id == null) failed = true else onOpenProject(id) }
    }

    Column(Modifier.verticalScroll(rememberScrollState())) {
        SubHeader(stringResource(R.string.ct_intro), onBack)
        Text(stringResource(R.string.intro_hint), Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodyMedium)
        Box(Modifier.fillMaxWidth().padding(16.dp), Alignment.Center) {
            Box(Modifier.then(if (aspect == AspectMode.TALL_9_16) Modifier.height(320.dp) else Modifier.fillMaxWidth()).aspectRatio(design.width.toFloat() / design.height).clip(RoundedCornerShape(8.dp)).background(Color.Black)) {
                preview?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize()) }
            }
        }
        OutlinedTextField(title, { title = it.take(60) }, Modifier.fillMaxWidth().padding(horizontal = 16.dp), label = { Text(stringResource(R.string.intro_title)) }, singleLine = true)
        OutlinedTextField(sub, { sub = it.take(80) }, Modifier.fillMaxWidth().padding(16.dp), label = { Text(stringResource(R.string.intro_subtitle)) }, singleLine = true)
        ChoiceChips(stringResource(R.string.intro_style), listOf(0 to stringResource(R.string.intro_style_bold), 1 to stringResource(R.string.intro_style_dark), 2 to stringResource(R.string.intro_style_neon)), style, { style = it })
        ChoiceChips(stringResource(R.string.editor_aspect), listOf(AspectMode.WIDE_16_9 to "16:9", AspectMode.TALL_9_16 to "9:16", AspectMode.SQUARE_1_1 to "1:1"), aspect, { aspect = it })
        SettingSlider(stringResource(R.string.intro_length), "${seconds.toInt()} s", seconds, 2f..8f, { seconds = it }, steps = 5)
        BigButton(stringResource(R.string.intro_new_project), { go(false, true) }, Modifier.fillMaxWidth().padding(horizontal = 16.dp), Icons.Rounded.Movie, enabled = !busy)
        if (projects.isNotEmpty()) {
            SectionHeader(stringResource(R.string.intro_add_to))
            ChoiceChips(null, projects.take(8).map { it.id to it.name }, target ?: "", { target = it })
            Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BigButton(stringResource(R.string.intro_as_intro), { go(false, false) }, Modifier.weight(1f), tonal = true, enabled = !busy && target != null)
                BigButton(stringResource(R.string.intro_as_outro), { go(true, false) }, Modifier.weight(1f), tonal = true, enabled = !busy && target != null)
            }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(16.dp))
        if (failed) Text(stringResource(R.string.intro_failed), Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error)
        Spacer(Modifier.height(24.dp))
    }
}

private fun introDesign(style: Int, kind: DesignKind, title: String, sub: String): Design {
    val big = when (kind) { DesignKind.SHORTS_COVER -> 0.075f; DesignKind.LOGO -> 0.1f; else -> 0.13f }
    val small = big * 0.45f
    fun text(t: String, y: Float, s: Float, c: Int, stroke: Float) = Layer(type = LayerType.TEXT, text = t, cy = y, size = s, color = c, strokeWidth = stroke)
    return when (style) {
        1 -> Design(name = title, kind = kind, bgTop = 0xFF101018.toInt(), bgBottom = 0xFF101018.toInt(), layers = listOfNotNull(
            Layer(type = LayerType.RECT, cy = 0.56f, w = 0.14f, h = 0.006f, color = 0xFFFF7A2F.toInt()), text(title, 0.46f, big, 0xFFFFFFFF.toInt(), 0f), if (sub.isNotBlank()) text(sub, 0.64f, small, 0xFFBDBDBD.toInt(), 0f) else null))
        2 -> Design(name = title, kind = kind, bgTop = 0xFF12002B.toInt(), bgBottom = 0xFF004D5E.toInt(), layers = listOfNotNull(
            text(title, 0.46f, big, 0xFF00E5FF.toInt(), 0.1f), if (sub.isNotBlank()) text(sub, 0.62f, small, 0xFFFF4081.toInt(), 0.08f) else null))
        else -> Design(name = title, kind = kind, bgTop = 0xFF5B3EE6.toInt(), bgBottom = 0xFFFF7A2F.toInt(), layers = listOfNotNull(
            text(title, 0.46f, big, 0xFFFFFFFF.toInt(), 0.08f), if (sub.isNotBlank()) text(sub, 0.62f, small, 0xFFFFFFFF.toInt(), 0f) else null))
    }
}
