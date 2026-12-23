package com.clipforge.feature.recorder

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import com.clipforge.core.ui.R

/**
 * Invisible activity that shows Android's screen-capture consent dialog and then starts the service.
 * Used by the Record button, the quick settings tile and the replay button.
 */
class RecordRequestActivity : ComponentActivity() {
    private val consent = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            val i = Intent(this, RecordingService::class.java).setAction(RecordingService.ACTION_START)
                .putExtra(RecordingService.EXTRA_RESULT_CODE, result.resultCode)
                .putExtra(RecordingService.EXTRA_DATA, result.data)
                .putExtra(RecordingService.EXTRA_REPLAY_ONLY, intent.getBooleanExtra(EXTRA_REPLAY_ONLY, false))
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
                val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                consent.launch(mpm.createScreenCaptureIntent())
            } catch (e: ActivityNotFoundException) {
                Toast.makeText(this, R.string.rec_error_projection_unavailable, Toast.LENGTH_LONG).show()
                finish()
            }
        }
    }

    companion object {
        const val EXTRA_REPLAY_ONLY = "replay_only"
        fun intent(context: Context, replayOnly: Boolean = false) =
            Intent(context, RecordRequestActivity::class.java).putExtra(EXTRA_REPLAY_ONLY, replayOnly)
    }
}
