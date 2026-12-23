package com.clipforge.app

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.clipforge.core.data.AppGraph
import com.clipforge.core.data.ThemeMode
import com.clipforge.core.ui.CfCard
import com.clipforge.core.ui.CfScreen
import com.clipforge.core.ui.ChoiceChips
import com.clipforge.core.ui.ClickableRow
import com.clipforge.core.ui.ConfirmDialog
import com.clipforge.core.ui.R
import com.clipforge.core.ui.SectionHeader

@Composable
fun SettingsScreen(onBack: () -> Unit, onPermissions: () -> Unit, onReplayGuide: () -> Unit, vm: SettingsViewModel = viewModel()) {
    val settings by AppGraph.settings.settings.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    var confirmRestore by remember { mutableStateOf<android.net.Uri?>(null) }

    val backupLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) vm.backupTo(uri)
    }
    val restoreLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) confirmRestore = uri
    }

    val doneBackup = stringResource(R.string.settings_backup_done)
    val doneRestore = stringResource(R.string.settings_restore_done)
    val errorText = stringResource(R.string.settings_backup_error)
    LaunchedEffect(message) {
        val m = message ?: return@LaunchedEffect
        vm.consumeMessage()
        snackbar.showSnackbar(
            when (m) {
                is SettingsMessage.BackupDone -> "$doneBackup (${m.files})"
                is SettingsMessage.RestoreDone -> "$doneRestore (${m.files})"
                is SettingsMessage.Error -> "$errorText ${m.detail}"
            }
        )
    }

    CfScreen(stringResource(R.string.settings_title), onBack, snackbar) { padding ->
        Column(Modifier.padding(padding).verticalScroll(rememberScrollState())) {
            SectionHeader(stringResource(R.string.settings_appearance))
            ChoiceChips(
                title = stringResource(R.string.settings_theme),
                options = listOf(
                    ThemeMode.SYSTEM to stringResource(R.string.theme_system),
                    ThemeMode.LIGHT to stringResource(R.string.theme_light),
                    ThemeMode.DARK to stringResource(R.string.theme_dark),
                ),
                selected = settings.themeMode,
                onSelect = vm::setTheme,
            )
            ChoiceChips(
                title = stringResource(R.string.settings_language),
                options = listOf(
                    "system" to stringResource(R.string.theme_system),
                    "en" to "English",
                    "hi" to "हिन्दी",
                ),
                selected = settings.language,
                onSelect = vm::setLanguage,
            )
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            SectionHeader(stringResource(R.string.settings_data))
            ClickableRow(stringResource(R.string.settings_backup), stringResource(R.string.settings_backup_desc), Icons.Rounded.Backup) {
                if (!busy) backupLauncher.launch(vm.suggestedBackupName())
            }
            ClickableRow(stringResource(R.string.settings_restore), stringResource(R.string.settings_restore_desc), Icons.Rounded.Restore) {
                if (!busy) restoreLauncher.launch(arrayOf("application/zip", "application/octet-stream"))
            }
            if (busy) CircularProgressIndicator(Modifier.padding(16.dp))
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            SectionHeader(stringResource(R.string.settings_about))
            ClickableRow(stringResource(R.string.settings_permissions), stringResource(R.string.settings_permissions_desc), Icons.Rounded.Security, onPermissions)
            ClickableRow(stringResource(R.string.settings_guide), null, Icons.Rounded.PlayCircle, onReplayGuide)
            CfCard(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                Column(Modifier.padding(16.dp)) {
                    Text(stringResource(R.string.settings_privacy), style = androidx.compose.material3.MaterialTheme.typography.titleMedium)
                    Text(stringResource(R.string.settings_privacy_desc), style = androidx.compose.material3.MaterialTheme.typography.bodyMedium)
                }
            }
            val context = androidx.compose.ui.platform.LocalContext.current
            val version = remember { runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "?" }
            Text(
                stringResource(R.string.settings_version, version),
                Modifier.padding(16.dp),
                style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
                color = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    confirmRestore?.let { uri ->
        ConfirmDialog(
            title = stringResource(R.string.settings_restore_confirm_title),
            message = stringResource(R.string.settings_restore_confirm_message),
            confirmText = stringResource(R.string.settings_restore),
            onConfirm = { vm.restoreFrom(uri); confirmRestore = null },
            onDismiss = { confirmRestore = null },
        )
    }
}
