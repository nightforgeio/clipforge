package com.clipforge.feature.recorder

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import com.clipforge.core.data.AppGraph
import com.clipforge.core.data.CaptureMode
import com.clipforge.core.ui.R

/**
 * Invisible activity that shows Android's screen-capture consent dialog and then starts the service.
 * On Android 14+, SINGLE_APP mode explicitly opens the system user-choice prompt ("A single app" or
 * "Entire screen"); public Android APIs let the user make that choice rather than forcing an app.
 */
class RecordRequestActivity : ComponentActivity() {
    private val consent = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            val mode = intent.getStringExtra(EXTRA_CAPTURE_MODE) ?: AppGraph.settings.current.recorder.captureMode.name
            val i = Intent(this, RecordingService::class.java).setAction(RecordingService.ACTION_START)
                .putExtra(RecordingService.EXTRA_RESULT_CODE, result.resultCode)
                .putExtra(RecordingService.EXTRA_DATA, result.data)
                .putExtra(RecordingService.EXTRA_REPLAY_ONLY, intent.getBooleanExtra(EXTRA_REPLAY_ONLY, false))
                .putExtra(RecordingService.EXTRA_CAPTURE_MODE, mode)
            try {
                ContextCompat.startForegroundService(this, i)
            } catch (e: Exception) {
                Toast.makeText(this, R.string.rec_error_start_service, Toast.LENGTH_LONG).show()
            }
        } else {
            Toast.makeText(this, R.string.rec_error_projection_denied, Toast.LENGTH_LONG).show()
        }
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (RecorderBus.isBusy) { finish(); return }
        if (savedInstanceState == null) {
            try {
                val modeName = intent.getStringExtra(EXTRA_CAPTURE_MODE) ?: AppGraph.settings.current.recorder.captureMode.name
                var mode = runCatching { CaptureMode.valueOf(modeName) }.getOrDefault(CaptureMode.SINGLE_APP)
                if (mode == CaptureMode.SINGLE_APP && AppGraph.settings.current.recorder.facecamEnabled) {
                    mode = CaptureMode.FULL_SCREEN
                    Toast.makeText(this, R.string.rec_facecam_fullscreen_notice, Toast.LENGTH_LONG).show()
                }
                val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                val requestIntent = if (Build.VERSION.SDK_INT >= 34) {
                    val config = if (mode == CaptureMode.SINGLE_APP) MediaProjectionConfig.createConfigForUserChoice()
                        else MediaProjectionConfig.createConfigForDefaultDisplay()
                    mpm.createScreenCaptureIntent(config)
                } else {
                    if (mode == CaptureMode.SINGLE_APP) Toast.makeText(this, R.string.rec_single_app_fallback, Toast.LENGTH_LONG).show()
                    mpm.createScreenCaptureIntent()
                }
                consent.launch(requestIntent)
            } catch (e: ActivityNotFoundException) {
                Toast.makeText(this, R.string.rec_error_projection_unavailable, Toast.LENGTH_LONG).show()
                finish()
            }
        }
    }

    companion object {
        const val EXTRA_REPLAY_ONLY = "replay_only"
        const val EXTRA_CAPTURE_MODE = "capture_mode"
        fun intent(context: Context, replayOnly: Boolean = false, captureMode: CaptureMode? = null) =
            Intent(context, RecordRequestActivity::class.java)
                .putExtra(EXTRA_REPLAY_ONLY, replayOnly)
                .putExtra(EXTRA_CAPTURE_MODE, (captureMode ?: AppGraph.settings.current.recorder.captureMode).name)
    }
}
