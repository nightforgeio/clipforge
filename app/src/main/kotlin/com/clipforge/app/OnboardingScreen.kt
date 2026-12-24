package com.clipforge.app

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material.icons.rounded.FiberManualRecord
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.clipforge.core.ui.BigButton
import com.clipforge.core.ui.BrandLogo
import androidx.compose.foundation.layout.widthIn
import com.clipforge.core.ui.R
import kotlinx.coroutines.launch

private data class Page(val icon: ImageVector, val title: Int, val body: Int)

private val pages = listOf(
    Page(Icons.Rounded.Movie, R.string.onb1_title, R.string.onb1_body),
    Page(Icons.Rounded.FiberManualRecord, R.string.onb2_title, R.string.onb2_body),
    Page(Icons.Rounded.ContentCut, R.string.onb3_title, R.string.onb3_body),
    Page(Icons.Rounded.AutoAwesome, R.string.onb4_title, R.string.onb4_body),
    Page(Icons.Rounded.Lock, R.string.onb5_title, R.string.onb5_body),
)

/** First-run guide. Also reachable again from Settings. */
@Composable
fun OnboardingScreen(onFinish: () -> Unit, onPermissions: () -> Unit) {
    val state = rememberPagerState { pages.size }
    val scope = rememberCoroutineScope()
    val last = state.currentPage == pages.lastIndex
    Surface(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.safeDrawingPadding().padding(24.dp).widthIn(max = 620.dp).fillMaxWidth()) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onFinish, modifier = Modifier.height(48.dp)) { Text(stringResource(R.string.onb_skip)) }
            }
            HorizontalPager(state, Modifier.weight(1f)) { i ->
                val p = pages[i]
                Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    if (i == 0) {
                        BrandLogo(Modifier.size(148.dp))
                    } else {
                        Box(Modifier.size(140.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
                            Icon(p.icon, null, Modifier.size(72.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
                        }
                    }
                    Spacer(Modifier.height(32.dp))
                    Text(stringResource(p.title), style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(12.dp))
                    Text(stringResource(p.body), style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Row(Modifier.fillMaxWidth().padding(vertical = 16.dp), horizontalArrangement = Arrangement.Center) {
                repeat(pages.size) { i ->
                    val active = i == state.currentPage
                    val w = animateDpAsState(if (active) 28.dp else 10.dp, label = "dot")
                    val c = animateColorAsState(if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline.copy(alpha = .4f), label = "dotc")
                    Box(Modifier.padding(4.dp).height(10.dp).size(w.value, 10.dp).clip(CircleShape).background(c.value))
                }
            }
            if (last) {
                BigButton(stringResource(R.string.onb_review_permissions), onPermissions, Modifier.fillMaxWidth(), tonal = true)
                Spacer(Modifier.height(8.dp))
                BigButton(stringResource(R.string.onb_start), onFinish, Modifier.fillMaxWidth())
            } else {
                BigButton(stringResource(R.string.onb_next), { scope.launch { state.animateScrollToPage(state.currentPage + 1) } }, Modifier.fillMaxWidth())
            }
        }
        }
    }
}
