package com.clipforge.feature.editor

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddCircle
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.clipforge.core.data.formatDuration
import com.clipforge.core.ui.BigButton
import com.clipforge.core.ui.CfCard
import com.clipforge.core.ui.ConfirmDialog
import com.clipforge.core.ui.EmptyState
import com.clipforge.core.ui.R
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Edit tab: list of drafts (projects autosave) and a button to start a new one from videos on the phone. */
@Composable
fun EditorHomeScreen(snackbar: SnackbarHostState, onOpen: (String) -> Unit, vm: EditorHomeViewModel = viewModel()) {
    val projects by vm.projects.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val failed by vm.failed.collectAsStateWithLifecycle()
    var deleting by remember { mutableStateOf<Project?>(null) }
    var renaming by remember { mutableStateOf<Project?>(null) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.refresh() }

    val defaultName = stringResource(R.string.editor_project_default_name)
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris: List<Uri> ->
        val name = defaultName + " " + SimpleDateFormat("MMM d HH:mm", Locale.getDefault()).format(Date())
        vm.create(uris, name, onOpen)
    }
    val failText = stringResource(R.string.editor_import_failed)
    LaunchedEffect(failed) { if (failed) { snackbar.showSnackbar(failText); vm.dismissFailure() } }

    Column(Modifier.fillMaxSize()) {
        BigButton(
            stringResource(R.string.editor_new_project), { picker.launch(arrayOf("video/*")) },
            Modifier.fillMaxWidth().padding(16.dp), Icons.Rounded.AddCircle, enabled = !busy,
        )
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (busy) CircularProgressIndicator(Modifier.align(Alignment.Center))
            else if (projects.isEmpty()) EmptyState(Icons.Rounded.Movie, stringResource(R.string.editor_empty_title), stringResource(R.string.editor_empty_message))
            else LazyColumn(contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(projects, key = { it.id }) { p ->
                    var menu by remember { mutableStateOf(false) }
                    CfCard(Modifier.fillMaxWidth(), onClick = { onOpen(p.id) }) {
                        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(p.name, style = MaterialTheme.typography.titleMedium, maxLines = 1)
                                Text(
                                    stringResource(R.string.editor_project_meta, p.clips.size, formatDuration(p.totalDurationMs), DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(p.updatedAt))),
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Box {
                                IconButton(onClick = { menu = true }, modifier = Modifier.size(48.dp)) { Icon(Icons.Rounded.MoreVert, stringResource(R.string.library_more)) }
                                DropdownMenu(menu, { menu = false }) {
                                    DropdownMenuItem(text = { Text(stringResource(R.string.editor_rename)) }, onClick = { menu = false; renaming = p })
                                    DropdownMenuItem(text = { Text(stringResource(R.string.action_delete)) }, onClick = { menu = false; deleting = p })
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    deleting?.let { p ->
        ConfirmDialog(stringResource(R.string.editor_delete_title), stringResource(R.string.editor_delete_message, p.name), stringResource(R.string.action_delete), { vm.delete(p.id); deleting = null }, { deleting = null })
    }
    renaming?.let { p ->
        TextInputDialog(stringResource(R.string.editor_rename), p.name, stringResource(R.string.action_ok), { vm.rename(p.id, it); renaming = null }, { renaming = null }, singleLine = true)
    }
}

/** Creates a project from a file in the library (used by "Edit in editor"). */
suspend fun createProjectFromFile(context: android.content.Context, file: java.io.File): String? =
    EditorRepository.createFromUris(context, listOf(Uri.fromFile(file)), file.nameWithoutExtension)?.id

