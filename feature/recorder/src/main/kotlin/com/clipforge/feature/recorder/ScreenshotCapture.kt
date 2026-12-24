package com.clipforge.feature.recorder

import android.app.Activity
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import android.app.ActivityManager
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import com.clipforge.core.data.AppGraph
import com.clipforge.core.data.GalleryExporter
import com.clipforge.core.data.GalleryResult
import com.clipforge.core.ui.R
import kotlinx.coroutines.runBlocking
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/** Transparent consent trampoline used by the button, Home shortcut, tile and home-screen widget. */
class ScreenshotRequestActivity : ComponentActivity() {
    private var pendingCapture: Pair<Int, Intent>? = null

    private val legacyPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        // Whether granted or not, the service captures and falls back to app storage with an honest message.
        pendingCapture?.let { (code, data) -> startCapture(code, data) }
        pendingCapture = null
        finish()
    }

    private val consent = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            val data = result.data!!
            if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P &&
                ContextCompat.checkSelfPermission(this, android.Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
            ) {
                pendingCapture = result.resultCode to data
                legacyPermission.launch(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
            } else {
                startCapture(result.resultCode, data)
                finish()
            }
        } else finish()
    }

    private fun startCapture(resultCode: Int, data: Intent) {
        val i = Intent(this, ScreenshotService::class.java)
            .putExtra(RecordingService.EXTRA_RESULT_CODE, resultCode)
            .putExtra(RecordingService.EXTRA_DATA, data)
        try {
            ContextCompat.startForegroundService(this, i)
        } catch (_: Exception) {
            Toast.makeText(this, R.string.rec_screenshot_failed, Toast.LENGTH_LONG).show()
        }
    }

    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        if (RecorderBus.isBusy) {
            Toast.makeText(this, R.string.rec_screenshot_busy, Toast.LENGTH_LONG).show()
            finish(); return
        }
        if (savedInstanceState == null) {
            try {
                val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                consent.launch(mpm.createScreenCaptureIntent())
            } catch (_: Exception) {
                Toast.makeText(this, R.string.rec_error_projection_unavailable, Toast.LENGTH_LONG).show()
                finish()
            }
        }
    }
}

/** Captures one RGBA frame through a non-secure VirtualDisplay, saves PNG, copies to gallery, exits. */
class ScreenshotService : Service() {
    @Volatile private var finished = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null || RecorderBus.isBusy) { stopSelf(); return START_NOT_STICKY }
        RecorderNotifications.ensureChannels(this)
        try {
            val type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION else 0
            ServiceCompat.startForeground(
                this, 4110,
                RecorderNotifications.simple(this, getString(R.string.screenshot_working)),
                type,
            )
        } catch (_: Exception) { stopSelf(); return START_NOT_STICKY }

        val resultCode = intent.getIntExtra(RecordingService.EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
        @Suppress("DEPRECATION")
        val data: Intent? = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(RecordingService.EXTRA_DATA, Intent::class.java)
            else intent.getParcelableExtra(RecordingService.EXTRA_DATA)
        Thread({ captureAndFinish(resultCode, data, startId) }, "cf-screenshot").start()
        return START_NOT_STICKY
    }

    private fun captureAndFinish(resultCode: Int, data: Intent?, startId: Int) {
        var projection: MediaProjection? = null
        var reader: ImageReader? = null
        var display: VirtualDisplay? = null
        var thread: HandlerThread? = null
        var savedFile: File? = null
        try {
            if (resultCode != Activity.RESULT_OK || data == null) throw IllegalStateException("Screen capture consent missing")
            val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val proj = mpm.getMediaProjection(resultCode, data) ?: throw IllegalStateException("Projection unavailable")
            projection = proj
            proj.registerCallback(object : MediaProjection.Callback() {}, Handler(Looper.getMainLooper()))
            val dm = (getSystemService(Context.DISPLAY_SERVICE) as DisplayManager).getDisplay(0)
            val metrics = android.util.DisplayMetrics()
            @Suppress("DEPRECATION") dm.getRealMetrics(metrics)
            val w = metrics.widthPixels.coerceAtLeast(1)
            val h = metrics.heightPixels.coerceAtLeast(1)
            val ir = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
            reader = ir
            val ht = HandlerThread("cf-shot-surface").also { it.start() }
            thread = ht
            display = proj.createVirtualDisplay("ClipForgeShot", w, h, metrics.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, ir.surface, null, Handler(ht.looper))
            Thread.sleep(220)
            val deadline = System.currentTimeMillis() + 5_000L
            var image = ir.acquireLatestImage()
            while (image == null && System.currentTimeMillis() < deadline) {
                Thread.sleep(80)
                image = ir.acquireLatestImage()
            }
            val frame = image ?: throw IllegalStateException("No frame captured")
            var bmp: Bitmap? = null
            try {
                val plane = frame.planes[0]
                val pixelStride = plane.pixelStride
                val rowStride = plane.rowStride
                val rowPadding = rowStride - pixelStride * w
                val paddedW = (rowStride / pixelStride).coerceAtLeast(w)
                val raw = Bitmap.createBitmap(paddedW, h, Bitmap.Config.ARGB_8888)
                plane.buffer.duplicate().apply { clear(); position(0) }.let { raw.copyPixelsFromBuffer(it) }
                bmp = Bitmap.createBitmap(raw, 0, 0, w, h)
                if (bmp !== raw) raw.recycle()
            } finally {
                frame.close()
            }
            val fileName = "Screenshot_" + SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date()) + ".png"
            val out = File(AppGraph.designsDir, fileName)
            out.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bmp.recycle()
            savedFile = out
            val gallery = runBlocking { GalleryExporter.copy(this@ScreenshotService, out) }
            val inGallery = gallery is GalleryResult.Success
            val title = if (inGallery) getString(R.string.rec_screenshot_saved)
            else getString(R.string.rec_screenshot_saved_private)
            Handler(Looper.getMainLooper()).post {
                Toast.makeText(this, "$title ${out.name}", Toast.LENGTH_LONG).show()
            }
            RecorderNotifications.result(this, title, if (gallery is GalleryResult.Success) gallery.location else out.name)
        } catch (e: Exception) {
            Log.w("ScreenshotService", "capture failed", e)
            savedFile?.delete()
            Handler(Looper.getMainLooper()).post {
                Toast.makeText(this, R.string.rec_screenshot_failed, Toast.LENGTH_LONG).show()
            }
        } finally {
            runCatching { display?.release() }
            runCatching { reader?.close() }
            thread?.quitSafely()
            runCatching { projection?.stop() }
            if (!finished) {
                finished = true
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                stopSelf(startId)
            }
        }
    }
}

/** Quick Settings tile for standalone screenshots. */
class ScreenshotTileService : android.service.quicksettings.TileService() {
    override fun onStartListening() {
        super.onStartListening()
        qsTile?.state = if (RecorderBus.isBusy) android.service.quicksettings.Tile.STATE_UNAVAILABLE else android.service.quicksettings.Tile.STATE_INACTIVE
        qsTile?.label = getString(R.string.rec_quick_screenshot)
        qsTile?.updateTile()
    }

    override fun onClick() {
        super.onClick()
        if (RecorderBus.isBusy) {
            android.widget.Toast.makeText(this, R.string.rec_screenshot_busy, android.widget.Toast.LENGTH_LONG).show()
            return
        }
        val i = Intent(this, ScreenshotRequestActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(android.app.PendingIntent.getActivity(this, 31, i, android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT))
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(i)
        }
    }
}
