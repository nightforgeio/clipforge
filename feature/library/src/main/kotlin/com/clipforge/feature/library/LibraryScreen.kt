package com.clipforge.feature.library

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SdStorage
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.clipforge.core.data.AppGraph
import com.clipforge.core.data.GalleryExporter
import com.clipforge.core.data.formatBytes
import com.clipforge.core.data.formatDuration
import com.clipforge.core.ui.CfCard
import com.clipforge.core.ui.ConfirmDialog
import com.clipforge.core.ui.EmptyState
import com.clipforge.core.ui.R
import java.io.File
import java.text.DateFormat
import java.util.Date

@Composable
fun LibraryScreen(
    snackbar: SnackbarHostState,
    onEdit: ((File) -> Unit)? = null,
    onVideoTool: ((String, File?) -> Unit)? = null,
    onPlayInApp: ((File) -> Unit)? = null,
    onHighlights: ((File) -> Unit)? = null,
    onOpenProject: ((String) -> Unit)? = null,
    vm: LibraryViewModel = viewModel(),
) {
    val items by vm.items.collectAsStateWithLifecycle()
    val query by vm.query.collectAsStateWithLifecycle()
    val filter by vm.filter.collectAsStateWithLifecycle()
    val loading by vm.loading.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val storage by vm.storage.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var pendingDelete by remember { mutableStateOf<LibraryItem?>(null) }
    var pendingSave by remember { mutableStateOf<LibraryItem?>(null) }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.refresh() }

    val storagePermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val item = pendingSave
        pendingSave = null
        if (granted && item != null) vm.saveToGallery(item)
        else if (!granted && item != null) vm.fail(context.getString(R.string.library_storage_permission_denied))
    }

    val msgSaved = stringResource(R.string.library_saved)
    val msgDeleted = stringResource(R.string.library_deleted)
    val msgFailed = stringResource(R.string.library_failed)
    val msgPerm = stringResource(R.string.library_storage_permission_needed)
    val msgPermDenied = stringResource(R.string.library_storage_permission_denied)
    LaunchedEffect(message) {
        val m = message ?: return@LaunchedEffect
        if (m is LibraryMessage.NeedsStoragePermission) {
            vm.consumeMessage()
            pendingSave = m.item
            storagePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            return@LaunchedEffect
        }
        val text = when (m) {
            is LibraryMessage.Saved -> "$msgSaved ${m.where}"
            LibraryMessage.Deleted -> msgDeleted
            is LibraryMessage.Failed -> "$msgFailed ${m.reason}"
            is LibraryMessage.NeedsStoragePermission -> msgPerm
        }
        snackbar.showSnackbar(text)
        // Consume after showing so the effect key change does not cancel the snackbar.
        if (vm.message.value == m) vm.consumeMessage()
    }

    Column(Modifier.fillMaxSize()) {
        OutlinedTextField(
            value = query,
            onValueChange = vm::setQuery,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            singleLine = true,
            shape = RoundedCornerShape(28.dp),
            placeholder = { Text(stringResource(R.string.library_search_hint)) },
            leadingIcon = { Icon(Icons.Rounded.Search, null) },
            trailingIcon = {
                if (query.isNotEmpty()) IconButton(onClick = { vm.setQuery("") }, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Rounded.Clear, stringResource(R.string.library_clear_search))
                }
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        )
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(LibraryFilter.entries) { f ->
                FilterChip(
                    selected = f == filter,
                    onClick = { vm.setFilter(f) },
                    label = {
                        Text(
                            stringResource(
                                when (f) {
                                    LibraryFilter.ALL -> R.string.library_filter_all
                                    LibraryFilter.RECORDINGS -> R.string.library_filter_recordings
                                    LibraryFilter.EXPORTS -> R.string.library_filter_exports
                                    LibraryFilter.DESIGNS -> R.string.library_filter_designs
                                }
                            ),
                            modifier = Modifier.padding(vertical = 8.dp),
                        )
                    },
                )
            }
        }
        if (onVideoTool != null) {
            CfCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.SdStorage, null, tint = MaterialTheme.colorScheme.primary)
                    Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                        Text(stringResource(R.string.library_storage_card, formatBytes(storage.totalAppBytes)), style = MaterialTheme.typography.labelLarge)
                        Text(stringResource(R.string.home_storage_free, formatBytes(storage.freeBytes)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TextButton(onClick = { onVideoTool("STORAGE", null) }) { Text(stringResource(R.string.library_tools_button)) }
                }
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                items.isEmpty() -> EmptyState(
                    Icons.Rounded.VideoLibrary,
                    stringResource(if (query.isBlank()) R.string.library_empty_title else R.string.library_no_results_title),
                    stringResource(if (query.isBlank()) R.string.library_empty_message else R.string.library_no_results_message),
                )
                else -> LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(items, key = { it.file.absolutePath }) { item ->
                        LibraryRow(
                            item,
                            onOpen = { open(context, item.file) { vm.fail(it) } },
                            onPlayInApp = if (onPlayInApp != null && item.isVideo) ({ onPlayInApp(item.file) }) else null,
                            onShare = { share(context, item.file) { vm.fail(it) } },
                            onSave = { vm.saveToGallery(item) },
                            onEdit = if (onEdit != null && item.isVideo) ({ onEdit(item.file) }) else null,
                            onHighlights = if (onHighlights != null && item.isVideo && File(item.file.path + ".markers.json").isFile) ({ onHighlights(item.file) }) else null,
                            onTool = if (onVideoTool != null && item.isVideo) ({ tool: String -> onVideoTool(tool, item.file) }) else null,
                            onDelete = { pendingDelete = item },
                        )
                    }
                }
            }
        }
    }

    pendingDelete?.let { item ->
        ConfirmDialog(
            title = stringResource(R.string.library_delete_title),
            message = stringResource(R.string.library_delete_message, item.name),
            confirmText = stringResource(R.string.action_delete),
            onConfirm = { vm.delete(item); pendingDelete = null },
            onDismiss = { pendingDelete = null },
        )
    }
}

@Composable
private fun LibraryRow(
    item: LibraryItem,
    onOpen: () -> Unit,
    onPlayInApp: (() -> Unit)?,
    onShare: () -> Unit,
    onSave: () -> Unit,
    onEdit: (() -> Unit)?,
    onHighlights: (() -> Unit)?,
    onTool: ((String) -> Unit)?,
    onDelete: () -> Unit,
) {
    val info by produceState(ThumbInfo(null, 0), item.file.absolutePath, item.modified) { value = ThumbnailLoader.load(item.file) }
    var menu by remember { mutableStateOf(false) }
    val date = remember(item.modified) { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(item.modified)) }
    CfCard(Modifier.fillMaxWidth(), onClick = onOpen) {
        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(84.dp, 64.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center,
            ) {
                info.bitmap?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                    ?: Icon(if (item.isAudio) Icons.Rounded.MusicNote else Icons.Rounded.Movie, null, tint = MaterialTheme.colorScheme.primary)
                if (info.durationMs > 0) {
                    Text(
                        formatDuration(info.durationMs),
                        Modifier.align(Alignment.BottomEnd).padding(3.dp).background(Color(0xAA000000), RoundedCornerShape(4.dp)).padding(horizontal = 4.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White,
                    )
                }
            }
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(item.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${formatBytes(item.sizeBytes)} · $date", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Box {
                IconButton(onClick = { menu = true }, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Rounded.MoreVert, stringResource(R.string.library_more))
                }
                DropdownMenu(menu, { menu = false }) {
                    if (onPlayInApp != null) DropdownMenuItem(text = { Text(stringResource(R.string.library_play_app)) }, leadingIcon = { Icon(Icons.Rounded.PlayCircle, null) }, onClick = { menu = false; onPlayInApp() })
                    DropdownMenuItem(text = { Text(stringResource(R.string.library_open)) }, onClick = { menu = false; onOpen() })
                    if (onEdit != null) DropdownMenuItem(text = { Text(stringResource(R.string.library_edit)) }, onClick = { menu = false; onEdit() })
                    if (onTool != null) {
                        DropdownMenuItem(text = { Text(stringResource(R.string.library_video_tools)) }, onClick = { menu = false; onTool("STUDIO") })
                        DropdownMenuItem(text = { Text(stringResource(R.string.library_compress_short)) }, onClick = { menu = false; onTool("COMPRESS") })
                        DropdownMenuItem(text = { Text(stringResource(R.string.library_gif_short)) }, onClick = { menu = false; onTool("GIF") })
                    }
                    if (onHighlights != null) DropdownMenuItem(text = { Text(stringResource(R.string.editor_highlights_button)) }, onClick = { menu = false; onHighlights() })
                    DropdownMenuItem(text = { Text(stringResource(R.string.library_share)) }, onClick = { menu = false; onShare() })
                    DropdownMenuItem(text = { Text(stringResource(R.string.library_save_gallery)) }, onClick = { menu = false; onSave() })
                    DropdownMenuItem(text = { Text(stringResource(R.string.action_delete)) }, onClick = { menu = false; onDelete() })
                }
            }
        }
    }
}

private fun uriFor(context: Context, file: File) = FileProvider.getUriForFile(context, AppGraph.fileProviderAuthority, file)

private fun open(context: Context, file: File, onError: (String) -> Unit) {
    try {
        val i = Intent(Intent.ACTION_VIEW).setDataAndType(uriFor(context, file), GalleryExporter.mimeFor(file))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(i)
    } catch (e: ActivityNotFoundException) {
        onError(context.getString(R.string.library_no_app_open))
    } catch (e: IllegalArgumentException) {
        onError(context.getString(R.string.library_not_shareable))
    }
}

private fun share(context: Context, file: File, onError: (String) -> Unit) {
    try {
        val send = Intent(Intent.ACTION_SEND).setType(GalleryExporter.mimeFor(file))
            .putExtra(Intent.EXTRA_STREAM, uriFor(context, file))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(Intent.createChooser(send, null))
    } catch (e: Exception) {
        onError(e.message ?: context.getString(R.string.library_share_failed))
    }
}
