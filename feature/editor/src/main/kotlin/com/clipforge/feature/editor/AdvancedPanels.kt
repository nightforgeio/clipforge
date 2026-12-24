package com.clipforge.feature.editor

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.clipforge.core.ui.ChoiceChips
import com.clipforge.core.ui.R
import com.clipforge.core.ui.SectionHeader
import com.clipforge.core.ui.SettingSlider
import com.clipforge.core.ui.SettingSwitch

@Composable
internal fun CensorPanel(p: Project, vm: EditorViewModel) {
    val c = p.censor
    SettingSwitch(stringResource(R.string.fx_censor_enable), stringResource(R.string.fx_censor_desc), c.enabled, { v -> vm.edit { it.copy(censor = c.copy(enabled = v)) } })
    if (!c.enabled) return
    ChoiceChips(stringResource(R.string.fx_censor_mode), listOf(1 to stringResource(R.string.fx_mosaic), 0 to stringResource(R.string.fx_blur), 2 to stringResource(R.string.fx_solid_bar)), c.mode, { m -> vm.edit { it.copy(censor = c.copy(mode = m)) } })
    ChoiceChips(
        stringResource(R.string.fx_preset_position),
        listOf(
            "tl" to stringResource(R.string.fx_top_left), "tr" to stringResource(R.string.fx_top_right),
            "center" to stringResource(R.string.fx_center), "bl" to stringResource(R.string.fx_bottom_left),
            "br" to stringResource(R.string.fx_bottom_right),
        ),
        selected = "",
        onSelect = { key ->
            val (x, y) = when (key) {
                "tl" -> 0.05f to 0.06f; "tr" -> 0.65f to 0.06f; "center" -> 0.35f to 0.39f; "bl" -> 0.05f to 0.72f; else -> 0.65f to 0.72f
            }
            vm.edit { it.copy(censor = c.copy(x = x, y = y, width = 0.3f, height = 0.22f)) }
        },
    )
    SettingSlider(stringResource(R.string.editor_pos_x), "${(c.x * 100).toInt()}%", c.x, 0f..(1f - c.width).coerceAtLeast(0.01f), { v -> vm.edit("cx") { it.copy(censor = c.copy(x = v)) } })
    SettingSlider(stringResource(R.string.editor_pos_y), "${(c.y * 100).toInt()}%", c.y, 0f..(1f - c.height).coerceAtLeast(0.01f), { v -> vm.edit("cy") { it.copy(censor = c.copy(y = v)) } })
    SettingSlider(stringResource(R.string.design_width_short), "${(c.width * 100).toInt()}%", c.width, 0.05f..0.9f, { v -> vm.edit("cw") { it.copy(censor = c.copy(width = v, x = c.x.coerceAtMost(1f - v))) } })
    SettingSlider(stringResource(R.string.design_height_short), "${(c.height * 100).toInt()}%", c.height, 0.05f..0.9f, { v -> vm.edit("ch") { it.copy(censor = c.copy(height = v, y = c.y.coerceAtMost(1f - v))) } })
    SettingSlider(stringResource(R.string.fx_strength), "${(c.strength * 100).toInt()}%", c.strength, 0.05f..1f, { v -> vm.edit("cs") { it.copy(censor = c.copy(strength = v)) } })
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun GreenScreenPanel(p: Project, vm: EditorViewModel) {
    val g = p.greenScreen
    val context = LocalContext.current
    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            EditorRepository.keepAccess(context, uri)
            vm.edit { it.copy(greenScreen = g.copy(backgroundImageUri = uri.toString())) }
        }
    }
    SettingSwitch(stringResource(R.string.fx_green_enable), stringResource(R.string.fx_green_desc), g.enabled, { v -> vm.edit { it.copy(greenScreen = g.copy(enabled = v)) } })
    if (!g.enabled) return
    SectionHeader(stringResource(R.string.fx_key_color))
    val keys = listOf(0xFF00FF00.toInt() to R.string.fx_green, 0xFF0000FF.toInt() to R.string.fx_blue, 0xFFFF00FF.toInt() to R.string.fx_magenta)
    ChoiceChips(options = keys.map { it.first to stringResource(it.second) }, selected = g.keyColor, onSelect = { col -> vm.edit { it.copy(greenScreen = g.copy(keyColor = col)) } })
    SettingSlider(stringResource(R.string.fx_similarity), "${(g.similarity * 100).toInt()}%", g.similarity, 0.15f..0.9f, { v -> vm.edit("gsim") { it.copy(greenScreen = g.copy(similarity = v)) } })
    SectionHeader(stringResource(R.string.fx_background_replace))
    val bgs = listOf(0xFF15151E.toInt() to R.string.fx_bg_dark, 0xFFFFFFFF.toInt() to R.string.fx_white, 0xFF5138D8.toInt() to R.string.fx_purple, 0xFFB84A16.toInt() to R.string.fx_orange, 0xFF007C80.toInt() to R.string.fx_teal)
    ChoiceChips(options = bgs.map { it.first to stringResource(it.second) }, selected = g.backgroundColor, onSelect = { col -> vm.edit { it.copy(greenScreen = g.copy(backgroundColor = col, backgroundImageUri = null)) } })
    FlowRow(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        AssistChip(onClick = { imagePicker.launch(arrayOf("image/*")) }, label = { Text(stringResource(if (g.backgroundImageUri.isNullOrBlank()) R.string.fx_pick_bg_image else R.string.fx_change_bg_image)) })
        if (!g.backgroundImageUri.isNullOrBlank()) TextButton(onClick = { vm.edit { it.copy(greenScreen = g.copy(backgroundImageUri = null)) } }) { Text(stringResource(R.string.fx_clear_bg_image)) }
    }
}
