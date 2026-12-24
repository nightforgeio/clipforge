package com.clipforge.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Alarm
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.PhonelinkSetup
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material.icons.rounded.ScreenShare
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.clipforge.core.ui.BigButton
import com.clipforge.core.ui.CfCard
import com.clipforge.core.ui.CfScreen
import com.clipforge.core.ui.R

private enum class Access { GRANTED, NOT_GRANTED, NO_PROMPT }

private class PermissionItem(
    val icon: ImageVector,
    val title: Int,
    val why: Int,
    val status: (Context) -> Access,
    val request: (@Composable () -> (() -> Unit))? = null,
)

private fun runtimeStatus(ctx: Context, p: String) =
    if (ContextCompat.checkSelfPermission(ctx, p) == PackageManager.PERMISSION_GRANTED) Access.GRANTED else Access.NOT_GRANTED

/** Lists every permission the app can use, in plain language, with its live status. */
@Composable
fun PermissionsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    var refresh by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refresh++ }

    val micLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { refresh++ }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { refresh++ }
    val storageLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { refresh++ }
    val cameraLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { refresh++ }

    fun openAppSettings() = context.startActivity(
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    )

    val items = buildList {
        add(PermissionItem(Icons.Rounded.Mic, R.string.perm_mic_title, R.string.perm_mic_why, { runtimeStatus(it, Manifest.permission.RECORD_AUDIO) }) {
            { micLauncher.launch(Manifest.permission.RECORD_AUDIO) }
        })
        if (Build.VERSION.SDK_INT >= 33) {
            add(PermissionItem(Icons.Rounded.Notifications, R.string.perm_notif_title, R.string.perm_notif_why, { runtimeStatus(it, Manifest.permission.POST_NOTIFICATIONS) }) {
                { notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }
            })
        }
        add(PermissionItem(Icons.Rounded.Layers, R.string.perm_overlay_title, R.string.perm_overlay_why, {
            if (Settings.canDrawOverlays(it)) Access.GRANTED else Access.NOT_GRANTED
        }) {
            {
                context.startActivity(
                    Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        })
        add(PermissionItem(Icons.Rounded.PhotoCamera, R.string.perm_camera_title, R.string.perm_camera_why, { runtimeStatus(it, Manifest.permission.CAMERA) }) {
            { cameraLauncher.launch(Manifest.permission.CAMERA) }
        })
        add(PermissionItem(Icons.Rounded.ScreenShare, R.string.perm_projection_title, R.string.perm_projection_why, { Access.NO_PROMPT }))
        if (Build.VERSION.SDK_INT <= 28) {
            add(PermissionItem(Icons.Rounded.SaveAlt, R.string.perm_storage_title, R.string.perm_storage_why, { runtimeStatus(it, Manifest.permission.WRITE_EXTERNAL_STORAGE) }) {
                { storageLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE) }
            })
        }
        add(PermissionItem(Icons.Rounded.PhonelinkSetup, R.string.perm_fgs_title, R.string.perm_fgs_why, { Access.NO_PROMPT }))
        add(PermissionItem(Icons.Rounded.Alarm, R.string.perm_boot_title, R.string.perm_boot_why, { Access.NO_PROMPT }))
        add(PermissionItem(Icons.Rounded.WifiOff, R.string.perm_internet_title, R.string.perm_internet_why, { Access.NO_PROMPT }))
    }

    CfScreen(stringResource(R.string.permissions_title), onBack) { padding ->
        Column(Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.permissions_intro), style = MaterialTheme.typography.bodyLarge)
            items.forEach { item ->
                @Suppress("UNUSED_EXPRESSION") refresh
                val status = item.status(context)
                CfCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(item.icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(28.dp))
                            Spacer(Modifier.width(12.dp))
                            Text(stringResource(item.title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                            when (status) {
                                Access.GRANTED -> Icon(Icons.Rounded.CheckCircle, stringResource(R.string.perm_status_granted), tint = MaterialTheme.colorScheme.tertiary)
                                Access.NOT_GRANTED -> Text(stringResource(R.string.perm_status_off), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelLarge)
                                Access.NO_PROMPT -> Text(stringResource(R.string.perm_status_info), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelLarge)
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(stringResource(item.why), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        val req = item.request
                        if (status == Access.NOT_GRANTED && req != null) {
                            Spacer(Modifier.height(12.dp))
                            val go = req()
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                BigButton(stringResource(R.string.perm_grant), go, tonal = true)
                                TextButton(onClick = ::openAppSettings, modifier = Modifier.height(56.dp)) { Text(stringResource(R.string.perm_open_settings)) }
                            }
                        }
                    }
                }
            }
        }
    }
}
