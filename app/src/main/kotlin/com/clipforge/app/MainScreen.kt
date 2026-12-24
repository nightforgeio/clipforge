package com.clipforge.app

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material.icons.rounded.FiberManualRecord
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.NewReleases
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.clipforge.core.ui.BrandLogo
import com.clipforge.core.ui.R
import com.clipforge.feature.creator.CreatorEntry
import com.clipforge.feature.editor.EditorHomeScreen
import com.clipforge.feature.library.LibraryScreen
import com.clipforge.feature.recorder.RecorderScreen

private data class Tab(val titleRes: Int, val icon: ImageVector)

private val tabs = listOf(
    Tab(R.string.nav_home, Icons.Rounded.Home),
    Tab(R.string.tab_record, Icons.Rounded.FiberManualRecord),
    Tab(R.string.tab_edit, Icons.Rounded.ContentCut),
    Tab(R.string.tab_library, Icons.Rounded.VideoLibrary),
    Tab(R.string.tab_create, Icons.Rounded.AutoAwesome),
)

/** Adaptive shell: bottom navigation on phones, NavigationRail on tablets/foldables/large windows. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(
    onSettings: () -> Unit,
    onWhatsNew: () -> Unit,
    onOpenProject: (String) -> Unit,
    onEditFile: (java.io.File) -> Unit,
) {
    var selected by rememberSaveable { mutableIntStateOf(0) }
    var pendingVideoTool by rememberSaveable { mutableStateOf<String?>(null) }
    val snackbar = remember { SnackbarHostState() }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val openVideoTool: (String) -> Unit = { tool -> pendingVideoTool = tool; selected = 4 }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 600.dp
        Scaffold(
            topBar = {
                TopAppBar(
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (selected == 0) {
                                BrandLogo(Modifier.size(32.dp))
                                Text("ClipForge", Modifier.padding(start = 10.dp), fontWeight = FontWeight.Bold)
                            } else {
                                Text(stringResource(tabs[selected].titleRes), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    },
                    actions = {
                        IconButton(onClick = onWhatsNew) { Icon(Icons.Rounded.NewReleases, stringResource(R.string.nav_whats_new)) }
                        IconButton(onClick = onSettings) { Icon(Icons.Rounded.Settings, stringResource(R.string.settings_title)) }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
                )
            },
            bottomBar = {
                if (!wide) {
                    NavigationBar {
                        tabs.forEachIndexed { i, t ->
                            NavigationBarItem(
                                selected = i == selected,
                                onClick = { selected = i },
                                icon = { Icon(t.icon, contentDescription = null, modifier = Modifier.size(23.dp)) },
                                label = { Text(stringResource(t.titleRes), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall) },
                            )
                        }
                    }
                }
            },
            snackbarHost = { SnackbarHost(snackbar) },
        ) { pad ->
            Row(Modifier.padding(pad).fillMaxSize()) {
                if (wide) {
                    NavigationRail {
                        Column(Modifier.padding(top = 12.dp), verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp)) {
                            tabs.forEachIndexed { i, t ->
                                NavigationRailItem(
                                    selected = i == selected,
                                    onClick = { selected = i },
                                    icon = { Icon(t.icon, contentDescription = null) },
                                    label = { Text(stringResource(t.titleRes), maxLines = 1) },
                                )
                            }
                        }
                    }
                }
                AnimatedContent(
                    targetState = selected,
                    modifier = Modifier.weight(1f),
                    transitionSpec = { fadeIn() togetherWith fadeOut() },
                    label = "main-tabs",
                ) { tab ->
                    when (tab) {
                        0 -> HomeScreen(
                            onRecord = { selected = 1 },
                            onEdit = { selected = 2 },
                            onLibrary = { selected = 3 },
                            onCreate = { selected = 4 },
                            onVideoTool = openVideoTool,
                            onFacecam = {
                                com.clipforge.core.data.AppGraph.settings.updateRecorder { it.copy(facecamEnabled = true) }
                                selected = 1
                            },
                            onEditFile = onEditFile,
                            onWhatsNew = onWhatsNew,
                        )
                        1 -> RecorderScreen(snackbar)
                        2 -> EditorHomeScreen(snackbar, onOpenProject)
                        3 -> LibraryScreen(snackbar, onPlayInApp = { f -> try { context.startActivity(com.clipforge.feature.editor.PlayerActivity.intent(context, android.net.Uri.fromFile(f).toString(), f.nameWithoutExtension)) } catch (_: Exception) {} },
                            onHighlights = { f ->
                                scope.launch {
                                    val suffix = context.getString(com.clipforge.core.ui.R.string.editor_highlights_suffix)
                                    val noneMsg = context.getString(com.clipforge.core.ui.R.string.hl_none_found)
                                    val hi = withContext(Dispatchers.IO) {
                                        runCatching {
                                            val base = com.clipforge.feature.editor.EditorRepository.createFromUris(
                                                context, listOf(android.net.Uri.fromFile(f)), f.nameWithoutExtension + " base"
                                            )
                                            if (base == null) return@runCatching null
                                            try {
                                                val plan = com.clipforge.feature.editor.HighlightPlanner.buildHighlightProject(
                                                    base, nameSuffix = suffix
                                                )
                                                if (plan != null) com.clipforge.feature.editor.EditorRepository.save(plan)
                                                plan
                                            } finally {
                                                runCatching { com.clipforge.feature.editor.EditorRepository.delete(base.id) }
                                            }
                                        }.getOrNull()
                                    }
                                    if (hi != null) onOpenProject(hi.id) else snackbar.showSnackbar(noneMsg)
                                }
                            }, onEdit = onEditFile, onVideoTool = { tool, file -> pendingVideoTool = if (file != null) "$tool|${android.net.Uri.fromFile(file).toString()}" else tool; selected = 4 }, onOpenProject = onOpenProject)
                        else -> CreatorEntry(snackbar, onOpenProject, initialVideoTool = pendingVideoTool, onConsumeInitialTool = { pendingVideoTool = null })
                    }
                }
            }
        }
    }
}
