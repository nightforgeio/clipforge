package com.clipforge.app

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material.icons.rounded.FiberManualRecord
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Text
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import com.clipforge.core.ui.CfScreen
import com.clipforge.core.ui.R
import com.clipforge.feature.creator.CreatorEntry
import com.clipforge.feature.editor.EditorHomeScreen
import com.clipforge.feature.library.LibraryScreen
import com.clipforge.feature.recorder.RecorderScreen

private data class Tab(val titleRes: Int, val icon: ImageVector)

private val tabs = listOf(
    Tab(R.string.tab_record, Icons.Rounded.FiberManualRecord),
    Tab(R.string.tab_edit, Icons.Rounded.ContentCut),
    Tab(R.string.tab_library, Icons.Rounded.VideoLibrary),
    Tab(R.string.tab_create, Icons.Rounded.AutoAwesome),
)

@Composable
fun MainScreen(onSettings: () -> Unit, onOpenProject: (String) -> Unit, onEditFile: (java.io.File) -> Unit) {
    var selected by rememberSaveable { mutableIntStateOf(0) }
    val snackbar = remember { SnackbarHostState() }
    CfScreen(
        title = stringResource(tabs[selected].titleRes),
        snackbarHostState = snackbar,
        actions = {
            IconButton(onClick = onSettings) { Icon(Icons.Rounded.Settings, stringResource(R.string.settings_title)) }
        },
        bottomBar = {
            NavigationBar {
                tabs.forEachIndexed { i, t ->
                    NavigationBarItem(
                        selected = i == selected,
                        onClick = { selected = i },
                        icon = { Icon(t.icon, null) },
                        label = { Text(stringResource(t.titleRes)) },
                    )
                }
            }
        },
    ) { padding ->
        Box(Modifier.padding(padding)) {
            AnimatedContent(selected, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "tabs") { tab ->
                when (tab) {
                    0 -> RecorderScreen(snackbar)
                    1 -> EditorHomeScreen(snackbar, onOpenProject)
                    2 -> LibraryScreen(snackbar, onEdit = onEditFile)
                    else -> CreatorEntry(snackbar, onOpenProject)
                }
            }
        }
    }
}
