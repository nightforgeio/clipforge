package com.clipforge.feature.editor

import android.app.PictureInPictureParams
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.util.Rational
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.clipforge.core.ui.ClipForgeTheme
import com.clipforge.core.data.AppGraph
import com.clipforge.core.data.ThemeMode
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.clipforge.core.ui.R

@androidx.annotation.OptIn(UnstableApi::class)
class PlayerActivity : AppCompatActivity() {
    private var pipMode by mutableStateOf(false)
    private var playerRef: ExoPlayer? = null
    private var aspectRatio by mutableStateOf(Rational(16, 9))

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uri = intent.getStringExtra(EXTRA_URI).orEmpty()
        val title = intent.getStringExtra(EXTRA_TITLE).orEmpty().ifBlank { getString(R.string.player_title_default) }
        setContent {
            val settings by AppGraph.settings.settings.collectAsStateWithLifecycle()
            val dark = when (settings.themeMode) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }
            ClipForgeTheme(darkTheme = dark) {
                PlayerContent(uri, title)
            }
        }
    }

    @androidx.annotation.OptIn(UnstableApi::class)
    @Composable
    private fun PlayerContent(uri: String, title: String) {
        val player = remember { ExoPlayer.Builder(this@PlayerActivity).build() }
        playerRef = player
        var ready by remember { mutableStateOf(false) }
        DisposableEffect(player) {
            val listener = object : Player.Listener {
                override fun onPlaybackStateChanged(playbackState: Int) { ready = playbackState != Player.STATE_IDLE && playbackState != Player.STATE_BUFFERING }
                override fun onVideoSizeChanged(videoSize: VideoSize) {
                    if (videoSize.width > 0 && videoSize.height > 0) {
                        aspectRatio = runCatching { Rational(videoSize.width, videoSize.height) }.getOrDefault(Rational(16, 9))
                    }
                }
            }
            player.addListener(listener)
            if (uri.isNotBlank()) {
                player.setMediaItem(MediaItem.fromUri(Uri.parse(uri)))
                player.prepare()
                player.playWhenReady = true
            }
            onDispose { playerRef = null; player.release() }
        }
        Surface(Modifier.fillMaxSize(), color = Color.Black) {
            Box(Modifier.fillMaxSize()) {
                AndroidView(
                    factory = { ctx ->
                        PlayerView(ctx).apply {
                            this.player = player
                            useController = true
                            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                        }
                    },
                    update = { it.player = player },
                    modifier = Modifier.fillMaxSize(),
                )
                if (!pipMode) {
                    Surface(
                        modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth(),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                    ) {
                        Column {
                            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                IconButton(onClick = { finish() }, modifier = Modifier.size(48.dp)) {
                                    Icon(Icons.Rounded.Close, stringResource(R.string.action_back))
                                }
                                Text(title, modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, maxLines = 1)
                                IconButton(onClick = { enterPip() }, modifier = Modifier.size(48.dp)) {
                                    Icon(Icons.Rounded.PictureInPictureAlt, stringResource(R.string.pip_button), tint = MaterialTheme.colorScheme.primary)
                                }
                            }
                        }
                    }
                    if (!ready) {
                        Text(stringResource(R.string.player_loading), color = Color.White, modifier = Modifier.align(Alignment.BottomCenter).padding(40.dp))
                    }
                }
            }
        }
    }

    private fun enterPip() {
        try {
            val params = PictureInPictureParams.Builder().setAspectRatio(aspectRatio).build()
            if (!enterPictureInPictureMode(params)) {
                Toast.makeText(this, R.string.pip_unavailable, Toast.LENGTH_SHORT).show()
            }
        } catch (_: Exception) {
            Toast.makeText(this, R.string.pip_unavailable, Toast.LENGTH_SHORT).show()
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (!pipMode && playerRef?.isPlaying == true) enterPip()
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        pipMode = isInPictureInPictureMode
    }

    companion object {
        private const val EXTRA_URI = "uri"
        private const val EXTRA_TITLE = "title"
        fun intent(context: Context, uri: String, title: String) =
            Intent(context, PlayerActivity::class.java).putExtra(EXTRA_URI, uri).putExtra(EXTRA_TITLE, title)
    }
}
