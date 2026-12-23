package com.clipforge.feature.editor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.SdStorage
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.clipforge.core.data.AppGraph
import com.clipforge.core.data.StoragePolicy
import com.clipforge.core.data.formatBytes
import com.clipforge.core.ui.BigButton
import com.clipforge.core.ui.CfCard
import com.clipforge.core.ui.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun StorageManagerPanel(modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    var refresh by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var freedBytes by remember { mutableStateOf<Long?>(null) }

    val data by produceState<StorageBreakdown?>(null, refresh) {
        value = withContext(Dispatchers.IO) {
            val referenced = EditorRepository.list().flatMap { p ->
            p.clips.map { it.uri } + p.audio.map { it.uri } + listOfNotNull(p.greenScreen.backgroundImageUri)
        }
            val clean = StorageCleaner.cleanableFiles(AppGraph.draftsMediaDir, AppGraph.exportsDir, referenced)
            StorageBreakdown(
                recordingsBytes = StorageCleaner.dirBytes(AppGraph.recordingsDir),
                exportsBytes = StorageCleaner.dirBytes(AppGraph.exportsDir),
                designsBytes = StorageCleaner.dirBytes(AppGraph.designsDir),
                draftsBytes = StorageCleaner.dirBytes(AppGraph.draftsMediaDir),
                freeBytes = StoragePolicy.freeBytes(AppGraph.recordingsDir),
                cleanableFiles = clean,
                cleanableBytes = clean.sumOf { it.length() },
            )
        }
    }

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        CfCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.SdStorage, null, tint = MaterialTheme.colorScheme.primary)
                    Text(stringResource(R.string.home_storage_title), Modifier.padding(start = 10.dp), style = MaterialTheme.typography.titleMedium)
                }
                Text(stringResource(R.string.home_storage_free, formatBytes(data?.freeBytes ?: 0L)), style = MaterialTheme.typography.bodyLarge)
                Text("Recordings: ${formatBytes(data?.recordingsBytes ?: 0L)} · Exports: ${formatBytes(data?.exportsBytes ?: 0L)}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("Designs/screenshots: ${formatBytes(data?.designsBytes ?: 0L)} · Draft media: ${formatBytes(data?.draftsBytes ?: 0L)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (data == null || busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        CfCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.storage_safe_clean), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.storage_safe_clean_desc), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(stringResource(R.string.storage_cleanable_count, data?.cleanableFiles?.size ?: 0, formatBytes(data?.cleanableBytes ?: 0L)), style = MaterialTheme.typography.bodyMedium)
                BigButton(
                    stringResource(R.string.storage_clean_button),
                    {
                        busy = true
                        scope.launch {
                            val files = data?.cleanableFiles.orEmpty()
                            val (_, freed) = withContext(Dispatchers.IO) {
                                // Re-derive references at cleanup time so a project created after the
                                // panel's last refresh cannot have its draft media deleted.
                                val referencedNow = EditorRepository.list().flatMap { p ->
                                    p.clips.map { it.uri } + p.audio.map { it.uri } + listOfNotNull(p.greenScreen.backgroundImageUri)
                                }
                                StorageCleaner.clean(files.filterNot { StorageCleaner.isProtected(it, referencedNow) })
                            }
                            freedBytes = freed
                            busy = false
                            refresh++
                        }
                    },
                    Modifier.fillMaxWidth(), Icons.Rounded.CleaningServices, enabled = !busy && (data?.cleanableFiles?.isNotEmpty() == true),
                )
            }
        }
        freedBytes?.let { freed ->
            Text(stringResource(R.string.storage_cleaned_result, formatBytes(freed)), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.tertiary, modifier = Modifier.padding(horizontal = 4.dp))
        }
        Text(stringResource(R.string.storage_delete_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
