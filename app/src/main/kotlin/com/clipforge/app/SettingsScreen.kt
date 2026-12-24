package com.clipforge.app

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Article
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Feedback
import androidx.compose.material.icons.rounded.OndemandVideo
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.SdStorage
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.clipforge.core.data.AppGraph
import com.clipforge.core.data.ThemeMode
import com.clipforge.core.ui.BigButton
import com.clipforge.core.ui.BrandLogo
import com.clipforge.core.ui.CfCard
import com.clipforge.core.ui.CfScreen
import com.clipforge.core.ui.ChoiceChips
import com.clipforge.core.ui.ClickableRow
import com.clipforge.core.ui.ConfirmDialog
import com.clipforge.core.ui.R
import com.clipforge.core.ui.SectionHeader
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    onPermissions: () -> Unit,
    onReplayGuide: () -> Unit,
    onWhatsNew: () -> Unit = {},
    onLicenses: () -> Unit = {},
    onStorage: () -> Unit = {},
    vm: SettingsViewModel = viewModel(),
) {
    val settings by AppGraph.settings.settings.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var confirmRestore by remember { mutableStateOf<Uri?>(null) }

    val backupLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) vm.backupTo(uri)
    }
    val restoreLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) confirmRestore = uri
    }

    val doneBackup = stringResource(R.string.settings_backup_done)
    val doneRestore = stringResource(R.string.settings_restore_done)
    val errorText = stringResource(R.string.settings_backup_error)
    val feedbackFailed = stringResource(R.string.feedback_failed)
    LaunchedEffect(message) {
        val m = message ?: return@LaunchedEffect
        snackbar.showSnackbar(
            when (m) {
                is SettingsMessage.BackupDone -> "$doneBackup (${m.files})"
                is SettingsMessage.RestoreDone -> "$doneRestore (${m.files})"
                is SettingsMessage.Error -> "$errorText ${m.detail}"
            }
        )
        if (vm.message.value == m) vm.consumeMessage()
    }

    val version = remember {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: com.clipforge.app.BuildConfig.VERSION_NAME
    }

    CfScreen(stringResource(R.string.settings_title), onBack, snackbar) { padding ->
        Column(Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            SectionHeader(stringResource(R.string.settings_appearance))
            SettingsCard {
                ChoiceChips(
                    title = stringResource(R.string.settings_theme),
                    options = listOf(ThemeMode.SYSTEM to stringResource(R.string.theme_system), ThemeMode.LIGHT to stringResource(R.string.theme_light), ThemeMode.DARK to stringResource(R.string.theme_dark)),
                    selected = settings.themeMode, onSelect = vm::setTheme,
                )
                ChoiceChips(
                    title = stringResource(R.string.settings_language),
                    options = listOf("system" to stringResource(R.string.theme_system), "en" to "English", "hi" to "हिन्दी"),
                    selected = settings.language, onSelect = vm::setLanguage,
                )
            }

            SectionHeader(stringResource(R.string.settings_data))
            SettingsCard {
                ClickableRow(stringResource(R.string.settings_backup), stringResource(R.string.settings_backup_desc), Icons.Rounded.Backup) {
                    if (!busy) backupLauncher.launch(vm.suggestedBackupName())
                }
                HorizontalDivider()
                ClickableRow(stringResource(R.string.settings_restore), stringResource(R.string.settings_restore_desc), Icons.Rounded.Restore) {
                    if (!busy) restoreLauncher.launch(arrayOf("application/zip", "application/octet-stream"))
                }
                HorizontalDivider()
                ClickableRow(stringResource(R.string.settings_storage_manager), stringResource(R.string.settings_storage_manager_desc), Icons.Rounded.SdStorage, onStorage)
                if (busy) Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 3.dp); Spacer(Modifier.width(12.dp)); Text(stringResource(R.string.rec_saving))
                }
            }

            SectionHeader(stringResource(R.string.settings_about))
            CfCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                Column {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        BrandLogo(Modifier.size(60.dp))
                        Column(Modifier.weight(1f).padding(start = 14.dp)) {
                            Text("ClipForge", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                            Text(stringResource(R.string.settings_version, version), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(stringResource(R.string.settings_developed_by), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                    HorizontalDivider()
                    ClickableRow(stringResource(R.string.settings_youtube), stringResource(R.string.settings_youtube_desc), Icons.Rounded.OndemandVideo) {
                        try { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/@kaizenff.official"))) }
                        catch (_: ActivityNotFoundException) { scope.launch { snackbar.showSnackbar(feedbackFailed) } }
                    }
                    ClickableRow(stringResource(R.string.nav_whats_new), stringResource(R.string.settings_whats_new_desc), Icons.Rounded.AutoAwesome, onWhatsNew)
                    ClickableRow(stringResource(R.string.settings_licenses), stringResource(R.string.settings_licenses_desc), Icons.Rounded.Article, onLicenses)
                    ClickableRow(stringResource(R.string.settings_permissions), stringResource(R.string.settings_permissions_desc), Icons.Rounded.Security, onPermissions)
                    ClickableRow(stringResource(R.string.settings_guide), null, Icons.Rounded.PlayCircle, onReplayGuide)
                    BigButton(stringResource(R.string.settings_feedback), {
                        val body = String.format(
                            context.getString(R.string.feedback_body),
                            android.os.Build.MANUFACTURER, android.os.Build.MODEL,
                            android.os.Build.VERSION.RELEASE, version,
                        )
                        val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                            .putExtra(Intent.EXTRA_SUBJECT, context.getString(R.string.feedback_subject) + " $version")
                            .putExtra(Intent.EXTRA_TEXT, body)
                        try { context.startActivity(Intent.createChooser(send, context.getString(R.string.settings_feedback))) }
                        catch (_: Exception) { scope.launch { snackbar.showSnackbar(feedbackFailed) } }
                    }, Modifier.fillMaxWidth().padding(16.dp), Icons.Rounded.Feedback, tonal = true)
                }
            }

            SectionHeader(stringResource(R.string.settings_privacy))
            CfCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                Text(stringResource(R.string.settings_privacy_desc), Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            // Section 7: clean, non-intrusive support card. QR itself comes from one replaceable PNG.
            SectionHeader(stringResource(R.string.settings_support))
            CfCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                Column(
                    Modifier.fillMaxWidth().padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(Icons.Rounded.Favorite, null, tint = MaterialTheme.colorScheme.secondary, modifier = Modifier.size(30.dp))
                    Text(stringResource(R.string.settings_support_title), style = MaterialTheme.typography.titleLarge)
                    Text(stringResource(R.string.settings_support_desc), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                    Image(
                        painter = painterResource(com.clipforge.app.R.drawable.support_qr),
                        contentDescription = stringResource(R.string.settings_support_title),
                        modifier = Modifier.size(228.dp).clip(RoundedCornerShape(24.dp)),
                        contentScale = ContentScale.Fit,
                    )
                    Text(stringResource(R.string.settings_support_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                }
            }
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

@Composable
private fun SettingsCard(content: @Composable () -> Unit) {
    CfCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) { content() }
}
