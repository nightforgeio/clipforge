package com.clipforge.feature.creator

import com.clipforge.core.data.AppGraph
import com.clipforge.core.ui.R
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.clipforge.core.ui.*
import com.clipforge.feature.editor.HindiCreatorPresets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.time.Instant
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Date

/* ============================== notes ============================== */

@Composable
internal fun NotesScreen(vm: CreatorViewModel, onBack: () -> Unit) {
    val notes by vm.notes.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    var title by rememberSaveable { mutableStateOf("") }
    var body by rememberSaveable { mutableStateOf("") }
    var confirmDelete by remember { mutableStateOf(false) }
    val untitled = stringResource(R.string.notes_untitled)

    fun close() {
        val id = editingId
        val existing = id != null && notes.any { it.id == id }
        if (id != null && (existing || title.isNotBlank() || body.isNotBlank())) vm.saveNote((notes.firstOrNull { it.id == id } ?: IdeaNote(id = id, title = "")).copy(title = title.ifBlank { untitled }, body = body))
        editingId = null
    }
    androidx.activity.compose.BackHandler(enabled = editingId != null) { close() }

    if (editingId != null) {
        Column(Modifier.padding(horizontal = 12.dp)) {
            SubHeader(stringResource(R.string.ct_notes), ::close) {
                IconButton(onClick = { confirmDelete = true }, modifier = Modifier.size(48.dp)) { Icon(Icons.Rounded.Delete, stringResource(R.string.action_delete)) }
            }
            OutlinedTextField(title, { title = it.take(100) }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.notes_title)) }, singleLine = true)
            OutlinedTextField(body, { body = it }, Modifier.fillMaxWidth().weight(1f).padding(top = 8.dp), label = { Text(stringResource(R.string.notes_body)) })
        }
        if (confirmDelete) ConfirmDialog(stringResource(R.string.notes_delete_title), stringResource(R.string.notes_delete_message), stringResource(R.string.action_delete), {
            editingId?.let { vm.deleteNote(it) }; editingId = null; confirmDelete = false
        }, { confirmDelete = false })
        return
    }
    val shown = notes.filter { query.isBlank() || it.title.contains(query, true) || it.body.contains(query, true) }
    Column {
        SubHeader(stringResource(R.string.ct_notes), onBack)
        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp), singleLine = true, leadingIcon = { Icon(Icons.Rounded.Search, null) }, placeholder = { Text(stringResource(R.string.library_search_hint)) })
        BigButton(stringResource(R.string.notes_new), { editingId = newNoteId(); title = ""; body = "" }, Modifier.fillMaxWidth().padding(16.dp), Icons.Rounded.Add)
        if (shown.isEmpty()) EmptyState(Icons.Rounded.Lightbulb, stringResource(R.string.notes_empty_title), stringResource(R.string.notes_empty_message))
        else LazyColumn(contentPadding = PaddingValues(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(shown, key = { it.id }) { n ->
                CfCard(Modifier.fillMaxWidth(), onClick = { editingId = n.id; title = n.title; body = n.body }) {
                    Column(Modifier.padding(14.dp)) {
                        Text(n.title, style = MaterialTheme.typography.titleMedium, maxLines = 1)
                        if (n.body.isNotBlank()) Text(n.body, style = MaterialTheme.typography.bodyMedium, maxLines = 2, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

private fun newNoteId() = com.clipforge.feature.editor.newId()

/* ============================== scripts ============================== */

private val SCRIPT_TEMPLATES = listOf(
    Triple("hook", R.string.script_hook_title, R.string.script_hook_body),
    Triple("tutorial", R.string.script_tutorial_title, R.string.script_tutorial_body),
    Triple("review", R.string.script_review_title, R.string.script_review_body),
    Triple("vlog", R.string.script_vlog_title, R.string.script_vlog_body),
    Triple("shorts", R.string.script_shorts_title, R.string.script_shorts_body),
    Triple("story", R.string.script_story_title, R.string.script_story_body),
)

@Composable
internal fun ScriptsScreen(vm: CreatorViewModel, onBack: () -> Unit, onTeleprompter: (String) -> Unit) {
    val scripts by vm.scripts.collectAsStateWithLifecycle()
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    var title by rememberSaveable { mutableStateOf("") }
    var body by rememberSaveable { mutableStateOf("") }
    var choosing by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val untitled = stringResource(R.string.notes_untitled)

    val scope = rememberCoroutineScope()
    fun save(): kotlinx.coroutines.Job? { val id = editingId ?: return null; return vm.saveScript(ScriptDoc(id = id, title = title.ifBlank { untitled }, body = body)) }
    fun close() {
        val id = editingId
        val existing = id != null && scripts.any { it.id == id }
        if (id != null && (existing || title.isNotBlank() || body.isNotBlank())) save()
        editingId = null
    }
    androidx.activity.compose.BackHandler(enabled = editingId != null) { close() }

    if (editingId != null) {
        Column(Modifier.padding(horizontal = 12.dp)) {
            SubHeader(stringResource(R.string.ct_scripts), ::close) {
                IconButton(onClick = {
                    val id = editingId
                    val job = save()
                    scope.launch { job?.join(); if (id != null) onTeleprompter(id) }
                }, modifier = Modifier.size(48.dp)) { Icon(Icons.Rounded.Subject, stringResource(R.string.ct_teleprompter)) }
                IconButton(onClick = { confirmDelete = true }, modifier = Modifier.size(48.dp)) { Icon(Icons.Rounded.Delete, stringResource(R.string.action_delete)) }
            }
            OutlinedTextField(title, { title = it.take(100) }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.notes_title)) }, singleLine = true)
            OutlinedTextField(body, { body = it }, Modifier.fillMaxWidth().weight(1f).padding(top = 8.dp), label = { Text(stringResource(R.string.script_body)) })
            Text(stringResource(R.string.script_words, body.trim().split(Regex("\\s+")).count { it.isNotEmpty() }), Modifier.padding(8.dp), style = MaterialTheme.typography.bodySmall)
        }
        if (confirmDelete) ConfirmDialog(stringResource(R.string.notes_delete_title), stringResource(R.string.notes_delete_message), stringResource(R.string.action_delete), {
            editingId?.let { vm.deleteScript(it) }; editingId = null; confirmDelete = false
        }, { confirmDelete = false })
        return
    }
    Column {
        SubHeader(stringResource(R.string.ct_scripts), onBack)
        BigButton(stringResource(R.string.script_new), { choosing = true }, Modifier.fillMaxWidth().padding(16.dp), Icons.Rounded.Add)
        if (scripts.isEmpty()) EmptyState(Icons.Rounded.Description, stringResource(R.string.script_empty_title), stringResource(R.string.script_empty_message))
        else LazyColumn(contentPadding = PaddingValues(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(scripts, key = { it.id }) { s ->
                CfCard(Modifier.fillMaxWidth(), onClick = { editingId = s.id; title = s.title; body = s.body }) {
                    Column(Modifier.padding(14.dp)) { Text(s.title, style = MaterialTheme.typography.titleMedium); Text(s.body, maxLines = 2, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }
        }
    }
    if (choosing) AlertDialog(
        onDismissRequest = { choosing = false },
        title = { Text(stringResource(R.string.script_choose_template)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                ClickableRow(stringResource(R.string.script_blank)) { choosing = false; editingId = newNoteId(); title = ""; body = "" }
                SCRIPT_TEMPLATES.forEach { (_, t, b) -> val tt = stringResource(t); val bb = stringResource(b)
                    ClickableRow(tt) { choosing = false; editingId = newNoteId(); title = tt; body = bb }
                }
            }
        },
        confirmButton = { TextButton(onClick = { choosing = false }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.action_cancel)) } },
    )
}

/* ============================== title / description / hashtags ============================== */

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TitlesScreen(snackbar: SnackbarHostState, onBack: () -> Unit) {
    var topic by rememberSaveable { mutableStateOf("") }
    var number by rememberSaveable { mutableStateOf("5") }
    var keywords by rememberSaveable { mutableStateOf("") }
    var descIdx by rememberSaveable { mutableStateOf(0) }
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val copied = stringResource(R.string.titles_copied)
    val vars = mapOf("topic" to topic, "number" to number, "title" to topic)
    val titles = listOf(R.string.tpl_title_1, R.string.tpl_title_2, R.string.tpl_title_3, R.string.tpl_title_4, R.string.tpl_title_5, R.string.tpl_title_6, R.string.tpl_title_7, R.string.tpl_title_8).map { TemplateEngine.fill(stringResource(it), vars) }
    val descs = listOf(R.string.tpl_desc_1, R.string.tpl_desc_2, R.string.tpl_desc_3).map { TemplateEngine.fill(stringResource(it), vars) }
    val tags = TemplateEngine.hashtags(topic, keywords)
    fun copy(text: String) { clipboard.setText(AnnotatedString(text)); scope.launch { snackbar.showSnackbar(copied) } }

    Column(Modifier.verticalScroll(rememberScrollState())) {
        SubHeader(stringResource(R.string.ct_titles), onBack)
        OutlinedTextField(topic, { topic = it.take(80) }, Modifier.fillMaxWidth().padding(horizontal = 16.dp), label = { Text(stringResource(R.string.titles_topic)) }, singleLine = true)
        Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(number, { number = it.filter(Char::isDigit).take(3) }, Modifier.weight(1f), label = { Text(stringResource(R.string.titles_number)) }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            OutlinedTextField(keywords, { keywords = it.take(200) }, Modifier.weight(2f), label = { Text(stringResource(R.string.titles_keywords)) }, singleLine = true)
        }
        SectionHeader(stringResource(R.string.titles_titles))
        titles.forEach { t -> CopyRow(t, titleLen = true) { copy(t) } }
        SectionHeader(stringResource(R.string.editor_hindi_text))
        val hindiTopic = topic.ifBlank { "गेमिंग" }
        HindiCreatorPresets.titles.forEach { tpl -> val t = TemplateEngine.fill(tpl, vars + mapOf("topic" to hindiTopic)); CopyRow(t, titleLen = true) { copy(t) } }
        SectionHeader(stringResource(R.string.titles_topic))
        HindiCreatorPresets.hooks.forEach { tpl -> val h = TemplateEngine.fill(tpl, mapOf("topic" to hindiTopic)); CopyRow(h, titleLen = false) { copy(h) } }
        TextButton(onClick = { copy(HindiCreatorPresets.baseTags.joinToString(" ")) }, modifier = Modifier.padding(horizontal = 16.dp).heightIn(min = 48.dp)) { Text(HindiCreatorPresets.baseTags.joinToString(" ")) }
        SectionHeader(stringResource(R.string.titles_description))
        ChoiceChips(options = listOf(0 to stringResource(R.string.titles_desc_basic), 1 to stringResource(R.string.titles_desc_tutorial), 2 to stringResource(R.string.titles_desc_review)), selected = descIdx, onSelect = { descIdx = it })
        CfCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) { Text(descs[descIdx], Modifier.padding(14.dp), style = MaterialTheme.typography.bodyMedium) }
        BigButton(stringResource(R.string.titles_copy_description), { copy(descs[descIdx] + if (tags.isNotEmpty()) "\n\n" + tags.joinToString(" ") else "") }, Modifier.fillMaxWidth().padding(16.dp), Icons.Rounded.ContentCopy, tonal = true)
        SectionHeader(stringResource(R.string.titles_hashtags))
        if (tags.isEmpty()) Text(stringResource(R.string.titles_hashtags_hint), Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        else {
            FlowRow(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) { tags.forEach { AssistChip(onClick = { copy(it) }, label = { Text(it, Modifier.padding(vertical = 8.dp)) }) } }
            BigButton(stringResource(R.string.titles_copy_all), { copy(tags.joinToString(" ")) }, Modifier.fillMaxWidth().padding(16.dp), Icons.Rounded.ContentCopy, tonal = true)
            Text(stringResource(R.string.titles_hashtags_note), Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun CopyRow(text: String, titleLen: Boolean, onCopy: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(onClick = onCopy).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(text, style = MaterialTheme.typography.bodyLarge)
            if (titleLen) Text("${text.length}/100", style = MaterialTheme.typography.bodySmall, color = if (text.length > 100) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(Icons.Rounded.ContentCopy, stringResource(R.string.titles_copy), tint = MaterialTheme.colorScheme.primary)
    }
}

/* ============================== upload checklist ============================== */

private val CHK_TEXT = mapOf(
    "hook" to R.string.chk_hook, "audio" to R.string.chk_audio, "cuts" to R.string.chk_cuts, "captions" to R.string.chk_captions,
    "title" to R.string.chk_title, "description" to R.string.chk_description, "tags" to R.string.chk_tags, "chapters" to R.string.chk_chapters, "language" to R.string.chk_language,
    "thumbnail" to R.string.chk_thumbnail, "endscreen" to R.string.chk_endscreen, "cards" to R.string.chk_cards, "playlist" to R.string.chk_playlist,
    "visibility" to R.string.chk_visibility, "schedule" to R.string.chk_schedule, "audience" to R.string.chk_audience, "share" to R.string.chk_share,
)
private val CHK_GROUP = mapOf("before" to R.string.chk_group_before, "details" to R.string.chk_group_details, "visuals" to R.string.chk_group_visuals, "publish" to R.string.chk_group_publish)

@Composable
internal fun ChecklistScreen(vm: CreatorViewModel, onBack: () -> Unit) {
    val lists by vm.checklists.collectAsStateWithLifecycle()
    var openId by rememberSaveable { mutableStateOf<String?>(null) }
    var creating by remember { mutableStateOf(false) }
    var addingItem by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val doc = lists.firstOrNull { it.id == openId }
    androidx.activity.compose.BackHandler(enabled = openId != null) { openId = null }

    if (doc == null) {
        Column {
            SubHeader(stringResource(R.string.ct_checklist), onBack)
            BigButton(stringResource(R.string.chk_new), { creating = true }, Modifier.fillMaxWidth().padding(16.dp), Icons.Rounded.Add)
            if (lists.isEmpty()) EmptyState(Icons.Rounded.Checklist, stringResource(R.string.chk_empty_title), stringResource(R.string.chk_empty_message))
            lists.forEach { c ->
                val (done, total) = Checklists.progress(c)
                CfCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp), onClick = { openId = c.id }) {
                    Column(Modifier.padding(14.dp)) {
                        Text(c.name, style = MaterialTheme.typography.titleMedium)
                        LinearProgressIndicator(progress = { if (total == 0) 0f else done / total.toFloat() }, Modifier.fillMaxWidth().padding(vertical = 8.dp))
                        Text("$done / $total", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        if (creating) com.clipforge.feature.editor.TextInputDialog(stringResource(R.string.chk_new), "", stringResource(R.string.action_ok), { n -> val c = ChecklistDoc(name = n); vm.saveChecklist(c); openId = c.id; creating = false }, { creating = false }, singleLine = true)
        return
    }
    val (done, total) = Checklists.progress(doc)
    Column(Modifier.verticalScroll(rememberScrollState())) {
        SubHeader(doc.name, { openId = null }) {
            IconButton(onClick = { confirmDelete = true }, modifier = Modifier.size(48.dp)) { Icon(Icons.Rounded.Delete, stringResource(R.string.action_delete)) }
        }
        LinearProgressIndicator(progress = { if (total == 0) 0f else done / total.toFloat() }, Modifier.fillMaxWidth().padding(horizontal = 16.dp))
        Text(stringResource(if (done == total) R.string.chk_all_done else R.string.chk_progress, done, total), Modifier.padding(16.dp), style = MaterialTheme.typography.titleMedium)
        Checklists.BUILT_IN.forEach { (group, ids) ->
            SectionHeader(stringResource(CHK_GROUP.getValue(group)))
            ids.forEach { id -> CheckRow(stringResource(CHK_TEXT.getValue(id)), id in doc.checked) { vm.mutateChecklist(doc.id) { Checklists.toggle(it, id) } } }
        }
        if (doc.custom.isNotEmpty()) SectionHeader(stringResource(R.string.chk_group_custom))
        doc.custom.forEach { text ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { CheckRow(text, "custom:$text" in doc.checked) { vm.mutateChecklist(doc.id) { Checklists.toggle(it, "custom:$text") } } }
                IconButton(onClick = { vm.mutateChecklist(doc.id) { it.copy(custom = it.custom - text, checked = it.checked - "custom:$text") } }, modifier = Modifier.size(48.dp)) { Icon(Icons.Rounded.Close, stringResource(R.string.action_delete)) }
            }
        }
        TextButton(onClick = { addingItem = true }, modifier = Modifier.padding(8.dp).heightIn(min = 48.dp)) { Text(stringResource(R.string.chk_add_item)) }
        Spacer(Modifier.height(24.dp))
    }
    if (addingItem) com.clipforge.feature.editor.TextInputDialog(stringResource(R.string.chk_add_item), "", stringResource(R.string.action_ok), { t -> vm.mutateChecklist(doc.id) { if (t in it.custom) it else it.copy(custom = it.custom + t) }; addingItem = false }, { addingItem = false }, singleLine = true)
    if (confirmDelete) ConfirmDialog(stringResource(R.string.notes_delete_title), stringResource(R.string.notes_delete_message), stringResource(R.string.action_delete), { vm.deleteChecklist(doc.id); openId = null; confirmDelete = false }, { confirmDelete = false })
}

@Composable
private fun CheckRow(text: String, checked: Boolean, onToggle: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(onClick = onToggle).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked, null)
        Text(text, Modifier.padding(start = 12.dp), style = MaterialTheme.typography.bodyLarge)
    }
}

/* ============================== calendar ============================== */

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CalendarScreen(vm: CreatorViewModel, snackbar: SnackbarHostState, onBack: () -> Unit) {
    val items by vm.calendar.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var editing by remember { mutableStateOf<CalendarItem?>(null) }
    var deleting by remember { mutableStateOf<CalendarItem?>(null) }
    val notifOff = stringResource(R.string.cal_notif_denied)
    val fmt = remember { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT) }
    val now = System.currentTimeMillis()
    val upcoming = items.filter { !it.done }
    val finished = items.filter { it.done }
    LaunchedEffect(Unit) { vm.refresh() }

    Column(Modifier.verticalScroll(rememberScrollState())) {
        SubHeader(stringResource(R.string.ct_calendar), onBack)
        BigButton(stringResource(R.string.cal_add), {
            editing = CalendarItem(title = "", dueAt = ((now / 3_600_000) + 24) * 3_600_000)
        }, Modifier.fillMaxWidth().padding(16.dp), Icons.Rounded.Add)
        if (items.isEmpty()) EmptyState(Icons.Rounded.CalendarMonth, stringResource(R.string.cal_empty_title), stringResource(R.string.cal_empty_message), Modifier.heightIn(min = 240.dp))
        if (upcoming.isNotEmpty()) SectionHeader(stringResource(R.string.cal_upcoming))
        (upcoming + finished).forEach { it ->
            val overdue = !it.done && it.dueAt < now
            CfCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp), onClick = { editing = it }) {
                Row(Modifier.padding(start = 4.dp, end = 4.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(it.done, { c -> vm.saveCalendar(it.copy(done = c)) })
                    Column(Modifier.weight(1f).alpha(if (it.done) 0.55f else 1f)) {
                        Text(it.title, style = MaterialTheme.typography.titleMedium, maxLines = 1)
                        Text(fmt.format(Date(it.dueAt)) + if (it.remind) "  🔔" else "", style = MaterialTheme.typography.bodySmall, color = if (overdue) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(onClick = { deleting = it }, modifier = Modifier.size(48.dp)) { Icon(Icons.Rounded.Delete, stringResource(R.string.action_delete)) }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
    editing?.let { item ->
        CalendarEditDialog(item, onDismiss = { editing = null }, onSave = { saved ->
            editing = null
            vm.saveCalendar(saved)
            val missing = saved.remind && Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            if (missing) scope.launch { snackbar.showSnackbar(notifOff) }
        })
    }
    deleting?.let { d -> ConfirmDialog(stringResource(R.string.notes_delete_title), stringResource(R.string.notes_delete_message), stringResource(R.string.action_delete), { vm.deleteCalendar(d.id); deleting = null }, { deleting = null }) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CalendarEditDialog(item: CalendarItem, onDismiss: () -> Unit, onSave: (CalendarItem) -> Unit) {
    val context = LocalContext.current
    var title by remember { mutableStateOf(item.title) }
    var notes by remember { mutableStateOf(item.notes) }
    var due by remember { mutableStateOf(item.dueAt) }
    var remind by remember { mutableStateOf(item.remind) }
    var lead by remember { mutableStateOf(item.leadMinutes) }
    var pickDate by remember { mutableStateOf(false) }
    var pickTime by remember { mutableStateOf(false) }
    var rationale by remember { mutableStateOf(false) }
    val fmt = remember { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT) }
    val zone = ZoneId.systemDefault()
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { _ -> onSave(item.copy(title = title.trim(), notes = notes, dueAt = due, remind = remind, leadMinutes = lead)) }

    fun finish() {
        val result = item.copy(title = title.trim(), notes = notes, dueAt = due, remind = remind, leadMinutes = lead)
        val needPermission = remind && Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        if (needPermission) rationale = true else onSave(result)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (item.title.isBlank()) R.string.cal_add else R.string.cal_edit)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(title, { title = it.take(100) }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.cal_what)) }, singleLine = true)
                OutlinedTextField(notes, { notes = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.notes_body)) }, minLines = 2)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { pickDate = true }, Modifier.weight(1f).heightIn(min = 48.dp)) { Text(java.text.DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(due))) }
                    OutlinedButton(onClick = { pickTime = true }, Modifier.weight(1f).heightIn(min = 48.dp)) { Text(java.text.DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(due))) }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.cal_remind), Modifier.weight(1f)); Switch(remind, { remind = it })
                }
                if (remind) ChoiceChips(options = listOf(0 to stringResource(R.string.cal_lead_0), 15 to stringResource(R.string.cal_lead_15), 60 to stringResource(R.string.cal_lead_60), 1440 to stringResource(R.string.cal_lead_1440)), selected = lead, onSelect = { lead = it })
                if (remind) Text(stringResource(R.string.cal_inexact_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { TextButton(onClick = { if (title.isNotBlank()) finish() }, enabled = title.isNotBlank(), modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.action_ok)) } },
        dismissButton = { TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.action_cancel)) } },
    )
    if (pickDate) {
        val st = rememberDatePickerState(initialSelectedDateMillis = Instant.ofEpochMilli(due).atZone(zone).toLocalDate().atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
        DatePickerDialog(
            onDismissRequest = { pickDate = false },
            confirmButton = { TextButton(onClick = {
                st.selectedDateMillis?.let { utc ->
                    val date = Instant.ofEpochMilli(utc).atZone(ZoneOffset.UTC).toLocalDate()
                    val time = Instant.ofEpochMilli(due).atZone(zone).toLocalTime()
                    due = LocalDateTime.of(date, time).atZone(zone).toInstant().toEpochMilli()
                }
                pickDate = false
            }) { Text(stringResource(R.string.action_ok)) } },
            dismissButton = { TextButton(onClick = { pickDate = false }) { Text(stringResource(R.string.action_cancel)) } },
        ) { DatePicker(st) }
    }
    if (pickTime) {
        val z = Instant.ofEpochMilli(due).atZone(zone)
        val st = rememberTimePickerState(z.hour, z.minute, android.text.format.DateFormat.is24HourFormat(context))
        AlertDialog(
            onDismissRequest = { pickTime = false },
            confirmButton = { TextButton(onClick = {
                due = LocalDateTime.of(z.toLocalDate(), LocalTime.of(st.hour, st.minute)).atZone(zone).toInstant().toEpochMilli(); pickTime = false
            }) { Text(stringResource(R.string.action_ok)) } },
            dismissButton = { TextButton(onClick = { pickTime = false }) { Text(stringResource(R.string.action_cancel)) } },
            text = { TimePicker(st) },
        )
    }
    if (rationale) RationaleDialog(stringResource(R.string.rec_ask_notif_title), stringResource(R.string.cal_notif_rationale), stringResource(R.string.perm_grant),
        { rationale = false; notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) },
        { rationale = false; onSave(item.copy(title = title.trim(), notes = notes, dueAt = due, remind = remind, leadMinutes = lead)) })
    @Suppress("UNUSED_VARIABLE") val unused = fmt
}

/* ============================== teleprompter ============================== */

@Composable
internal fun TeleprompterPicker(vm: CreatorViewModel, onBack: () -> Unit, onRun: (String) -> Unit) {
    val scripts by vm.scripts.collectAsStateWithLifecycle()
    var quick by rememberSaveable { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val quickTitle = stringResource(R.string.prompter_quick_title)
    Column(Modifier.verticalScroll(rememberScrollState())) {
        SubHeader(stringResource(R.string.ct_teleprompter), onBack)
        Text(stringResource(R.string.prompter_hint), Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodyMedium)
        SectionHeader(stringResource(R.string.prompter_from_scripts))
        if (scripts.isEmpty()) Text(stringResource(R.string.prompter_no_scripts), Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        scripts.forEach { s -> ClickableRow(s.title, "${s.body.length} ${stringResource(R.string.prompter_chars)}", Icons.Rounded.PlayArrow) { onRun(s.id) } }
        SectionHeader(stringResource(R.string.prompter_quick))
        OutlinedTextField(quick, { quick = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp).heightIn(min = 140.dp), label = { Text(stringResource(R.string.prompter_paste)) })
        BigButton(stringResource(R.string.prompter_start), {
            val s = ScriptDoc(id = "quick", title = quickTitle, body = quick)
            scope.launch { vm.saveScript(s).join(); onRun("quick") }
        }, Modifier.fillMaxWidth().padding(16.dp), Icons.Rounded.PlayArrow, enabled = quick.isNotBlank())
    }
}

@Composable
internal fun TeleprompterScreen(scriptId: String, onBack: () -> Unit) {
    var script by remember { mutableStateOf<ScriptDoc?>(null) }
    LaunchedEffect(scriptId) {
        AppGraph.dataRevision.collect {
            val (rev, doc) = withContext(Dispatchers.IO) {
                AppGraph.withDataReadLock {
                    AppGraph.dataRevision.value to runCatching { CreatorStores.scripts.read(scriptId) }.getOrNull()
                }
            }
            if (rev == AppGraph.dataRevision.value) script = doc
        }
    }
    var playing by remember { mutableStateOf(false) }
    var speed by rememberSaveable { mutableStateOf(60f) }
    var fontSp by rememberSaveable { mutableStateOf(40f) }
    var mirror by rememberSaveable { mutableStateOf(false) }
    var showControls by remember { mutableStateOf(true) }
    val scroll = rememberScrollState()
    val view = LocalView.current
    androidx.activity.compose.BackHandler { onBack() }
    DisposableEffect(Unit) { view.keepScreenOn = true; onDispose { view.keepScreenOn = false } }
    LaunchedEffect(playing, speed) {
        if (!playing) return@LaunchedEffect
        var last = androidx.compose.runtime.withFrameNanos { it }
        while (playing) {
            val now = androidx.compose.runtime.withFrameNanos { it }
            scroll.scrollBy(speed * (now - last) / 1_000_000_000f)
            last = now
            if (scroll.value >= scroll.maxValue) playing = false
        }
    }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        Column(
            Modifier.fillMaxSize().verticalScroll(scroll).graphicsLayer(scaleX = if (mirror) -1f else 1f)
                .pointerInput(Unit) { detectTapGestures { playing = !playing; showControls = !playing } }
                .padding(horizontal = 24.dp),
        ) {
            Spacer(Modifier.height(260.dp))
            Text(script?.body.orEmpty(), color = Color.White, fontSize = fontSp.sp, lineHeight = (fontSp * 1.35f).sp)
            Spacer(Modifier.height(600.dp))
        }
        Box(Modifier.fillMaxWidth().height(3.dp).background(Color(0x66FF5252)).align(Alignment.Center))
        if (showControls || !playing) Surface(Modifier.align(Alignment.BottomCenter).fillMaxWidth(), color = Color(0xE6101018)) {
            Column(Modifier.padding(12.dp).navigationBarsPadding()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onBack, modifier = Modifier.size(56.dp)) { Icon(Icons.Rounded.Close, stringResource(R.string.action_back), tint = Color.White) }
                    IconButton(onClick = { playing = !playing; showControls = !playing }, modifier = Modifier.size(56.dp)) {
                        Icon(if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, stringResource(if (playing) R.string.action_pause else R.string.editor_play), tint = Color.White, modifier = Modifier.size(36.dp))
                    }
                    Text(script?.title.orEmpty(), color = Color.White, maxLines = 1, modifier = Modifier.weight(1f))
                    Text(stringResource(R.string.prompter_mirror), color = Color.White); Spacer(Modifier.width(8.dp)); Switch(mirror, { mirror = it })
                }
                Text(stringResource(R.string.prompter_speed), color = Color.White, style = MaterialTheme.typography.labelLarge)
                Slider(speed, { speed = it }, valueRange = 15f..300f, modifier = Modifier.heightIn(min = 48.dp))
                Text(stringResource(R.string.prompter_size), color = Color.White, style = MaterialTheme.typography.labelLarge)
                Slider(fontSp, { fontSp = it }, valueRange = 24f..80f, modifier = Modifier.heightIn(min = 48.dp))
            }
        }
    }
}

@Composable
fun CreatorEntry(
    snackbar: SnackbarHostState,
    onOpenProject: (String) -> Unit,
    initialVideoTool: String? = null,
    onConsumeInitialTool: () -> Unit = {},
) = CreatorHub(snackbar, onOpenProject, initialVideoTool, onConsumeInitialTool)
