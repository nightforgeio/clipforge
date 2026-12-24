package com.clipforge.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.clipforge.core.data.AppGraph
import com.clipforge.core.ui.BrandLogo
import com.clipforge.core.ui.CfCard
import com.clipforge.core.ui.CfScreen
import com.clipforge.core.ui.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun WhatsNewScreen(onBack: () -> Unit) {
    LaunchedEffect(Unit) { AppGraph.settings.update { it.copy(lastSeenChangelog = "0.2.0") } }
    CfScreen(stringResource(R.string.whats_new_title), onBack) { pad ->
        Column(Modifier.padding(pad).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            RowHero()
            val items = listOf(R.string.wn_1, R.string.wn_2, R.string.wn_3, R.string.wn_4, R.string.wn_5, R.string.wn_6, R.string.wn_7, R.string.wn_8)
            items.forEach { res ->
                CfCard(Modifier.fillMaxWidth()) {
                    Text(stringResource(res), Modifier.padding(16.dp), style = MaterialTheme.typography.bodyLarge)
                }
            }
            Text(stringResource(R.string.wn_honest_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun RowHero() {
    CfCard(Modifier.fillMaxWidth()) {
        androidx.compose.foundation.layout.Row(Modifier.padding(18.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            BrandLogo(Modifier.size(52.dp))
            Column(Modifier.padding(start = 14.dp)) {
                Text(stringResource(R.string.whats_new_version), style = MaterialTheme.typography.headlineSmall)
                Text(stringResource(R.string.settings_developed_by), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

@Composable
fun LicensesScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    var text by remember(context) { androidx.compose.runtime.mutableStateOf<String?>(null) }
    LaunchedEffect(context) {
        text = withContext(Dispatchers.IO) { runCatching { context.resources.openRawResource(com.clipforge.app.R.raw.oss_licenses).bufferedReader().use { it.readText() } }.getOrNull() }
    }
    CfScreen(stringResource(R.string.licenses_title), onBack) { pad ->
        Column(Modifier.padding(pad).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(stringResource(R.string.licenses_intro), style = MaterialTheme.typography.bodyLarge)
            Text(stringResource(R.string.licenses_apache_note), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (text == null) CircularProgressIndicator(Modifier.padding(16.dp))
            else Text(text.orEmpty(), style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
fun StorageScreen(onBack: () -> Unit) {
    CfScreen(stringResource(R.string.settings_storage_manager), onBack) { pad ->
        com.clipforge.feature.editor.StorageManagerPanel(Modifier.padding(pad).padding(16.dp))
    }
}
