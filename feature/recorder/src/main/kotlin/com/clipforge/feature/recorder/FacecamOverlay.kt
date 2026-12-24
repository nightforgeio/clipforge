package com.clipforge.feature.recorder

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Matrix
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.graphics.drawable.GradientDrawable
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Log
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.core.content.ContextCompat
import kotlin.math.max
import kotlin.math.min

/**
 * Non-secure rounded Camera2 preview window. Because it is not FLAG_SECURE, full-screen MediaProjection
 * captures it like part of the screen. Double-tap flips front/back camera; drag repositions it.
 */
class FacecamOverlay(
    private val ctx: Context,
    sizeLevel: Int,
    startFront: Boolean,
    private val onFailure: () -> Unit,
) {
    private val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val displayManager = ctx.getSystemService(Context.DISPLAY_SERVICE) as android.hardware.display.DisplayManager
    private val density = ctx.resources.displayMetrics.density
    private fun dp(v: Int) = (v * density).toInt()
    private val displayListener = object : android.hardware.display.DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) {}
        override fun onDisplayRemoved(displayId: Int) {}
        override fun onDisplayChanged(displayId: Int) { mainHandler.post { configureTransform() } }
    }
    private var displayRegistered = false
    private val fraction = listOf(0.22f, 0.30f, 0.38f)[sizeLevel.coerceIn(0, 2)]
    private val viewSize = (ctx.resources.displayMetrics.widthPixels * fraction).toInt().coerceAtLeast(dp(96))

    private val root = FrameLayout(ctx).apply {
        background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(22).toFloat()
            setColor(0xFF171724.toInt())
            setStroke(dp(3), 0xFF7C6CFF.toInt())
        }
        setPadding(dp(3), dp(3), dp(3), dp(3))
        elevation = dp(8).toFloat()
    }
    private val textureView = TextureView(ctx)
    private val params = WindowManager.LayoutParams(
        viewSize, viewSize,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        val sw = ctx.resources.displayMetrics.widthPixels
        x = (sw - viewSize - dp(18)).coerceAtLeast(dp(8))
        y = dp(120)
    }

    private var thread: HandlerThread? = null
    private var camHandler: Handler? = null
    private var cameraDevice: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var previewSurface: Surface? = null
    private var cameraId: String? = null
    private var sensorOrientation = 90
    private var previewWidth = 640
    private var previewHeight = 480
    private var currentFront = startFront
    private var released = false
    private var failureSent = false
    private val cameraLock = Any()

    private val gestureDetector = GestureDetector(ctx, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean = true
        override fun onDoubleTap(e: MotionEvent): Boolean { flipCamera(); return true }
        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, distanceX: Float, distanceY: Float): Boolean {
            val maxX = (ctx.resources.displayMetrics.widthPixels - viewSize).coerceAtLeast(0)
            val maxY = (ctx.resources.displayMetrics.heightPixels - viewSize).coerceAtLeast(0)
            params.x = (params.x - distanceX.toInt()).coerceIn(0, maxX)
            params.y = (params.y - distanceY.toInt()).coerceIn(0, maxY)
            runCatching { wm.updateViewLayout(root, params) }
            return true
        }
    })

    init {
        root.setOnTouchListener { _, event -> gestureDetector.onTouchEvent(event); true }
    }

    fun start(): Boolean {
        if (ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) return false
        val th = HandlerThread("cf-facecam-camera").also { it.start() }
        thread = th; camHandler = Handler(th.looper)
        root.addView(textureView, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        textureView.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) { openForSurface(st) }
            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) { configureTransform() }
            override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean { closeCamera(); return true }
            override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
        }
        return try {
            wm.addView(root, params)
            if (!displayRegistered) {
                runCatching { displayManager.registerDisplayListener(displayListener, mainHandler) }
                displayRegistered = true
            }
            if (textureView.isAvailable) textureView.surfaceTexture?.let { openForSurface(it) }
            true
        } catch (_: Exception) {
            fail(); false
        }
    }

    private fun chooseCamera(manager: CameraManager, front: Boolean): Pair<String, CameraCharacteristics>? {
        val ids = manager.cameraIdList
        val preferred = ids.firstOrNull { id ->
            val facing = manager.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING)
            facing == if (front) CameraCharacteristics.LENS_FACING_FRONT else CameraCharacteristics.LENS_FACING_BACK
        } ?: ids.firstOrNull()
        return preferred?.let { it to manager.getCameraCharacteristics(it) }
    }

    @SuppressLint("MissingPermission")
    private fun openForSurface(st: SurfaceTexture) {
        if (released) return
        synchronized(cameraLock) {
            closeCameraLocked()
            try {
                val manager = ctx.getSystemService(Context.CAMERA_SERVICE) as CameraManager
                val chosen = chooseCamera(manager, currentFront) ?: run { fail(); return }
                cameraId = chosen.first
                val chars = chosen.second
                sensorOrientation = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
                val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                val sizes = map?.getOutputSizes(SurfaceTexture::class.java)?.filter { it.width <= 1280 && it.height <= 1280 }
                val chosenSize = sizes?.minByOrNull { kotlin.math.abs(it.width.toLong() * it.height - 640L * 480L) }
                    ?: android.util.Size(640, 480)
                previewWidth = chosenSize.width; previewHeight = chosenSize.height
                st.setDefaultBufferSize(previewWidth, previewHeight)
                manager.openCamera(chosen.first, object : CameraDevice.StateCallback() {
                    override fun onOpened(device: CameraDevice) {
                        synchronized(cameraLock) {
                            if (released) { device.close(); return }
                            cameraDevice = device
                            createSessionLocked(device, st)
                        }
                    }
                    override fun onDisconnected(device: CameraDevice) { device.close(); fail() }
                    override fun onError(device: CameraDevice, error: Int) { Log.w(TAG, "camera error $error"); device.close(); fail() }
                }, camHandler)
            } catch (_: Exception) {
                fail()
            }
        }
    }

    private fun createSessionLocked(device: CameraDevice, st: SurfaceTexture) {
        try {
            val surface = Surface(st)
            previewSurface = surface
            device.createCaptureSession(listOf(surface), object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(s: CameraCaptureSession) {
                    synchronized(cameraLock) {
                        if (released || device !== cameraDevice) { s.close(); return }
                        session = s
                        try {
                            val req = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                                addTarget(surface)
                                set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
                            }.build()
                            s.setRepeatingRequest(req, null, camHandler)
                            configureTransform()
                        } catch (_: Exception) { fail() }
                    }
                }
                override fun onConfigureFailed(s: CameraCaptureSession) { fail() }
            }, camHandler)
        } catch (_: Exception) {
            fail()
        }
    }

    private fun flipCamera() {
        if (released) return
        currentFront = !currentFront
        val st = textureView.surfaceTexture ?: return
        openForSurface(st)
    }

    private fun configureTransform() {
        if (released || textureView.width <= 0 || textureView.height <= 0) return
        val viewW = textureView.width.toFloat(); val viewH = textureView.height.toFloat()
        val displayDegrees = when (wm.defaultDisplay.rotation) {
            Surface.ROTATION_90 -> 90
            Surface.ROTATION_180 -> 180
            Surface.ROTATION_270 -> 270
            else -> 0
        }
        // Back camera counters the display rotation; front camera adds it, then the preview is mirrored.
        val degrees = if (currentFront) {
            ((sensorOrientation + displayDegrees) % 360 + 360) % 360
        } else {
            ((sensorOrientation - displayDegrees) % 360 + 360) % 360
        }
        val crop = min(previewWidth, previewHeight).toFloat()
        val src = RectF((previewWidth - crop) / 2f, (previewHeight - crop) / 2f, (previewWidth + crop) / 2f, (previewHeight + crop) / 2f)
        val dst = RectF(0f, 0f, viewW, viewH)
        val matrix = Matrix()
        matrix.setRectToRect(src, dst, Matrix.ScaleToFit.FILL)
        matrix.postRotate(degrees.toFloat(), viewW / 2f, viewH / 2f)
        if (currentFront) matrix.postScale(-1f, 1f, viewW / 2f, viewH / 2f)
        root.post { if (!released) textureView.setTransform(matrix) }
    }

    private fun closeCamera() { synchronized(cameraLock) { closeCameraLocked() } }

    private fun closeCameraLocked() {
        runCatching { session?.close() }; session = null
        runCatching { cameraDevice?.close() }; cameraDevice = null
        runCatching { previewSurface?.release() }; previewSurface = null
    }

    private fun fail() {
        mainHandler.post {
            if (released || failureSent) return@post
            failureSent = true
            release()
            onFailure()
        }
    }

    fun release() {
        if (released) return
        released = true
        if (displayRegistered) {
            runCatching { displayManager.unregisterDisplayListener(displayListener) }
            displayRegistered = false
        }
        closeCamera()
        try { wm.removeView(root) } catch (_: Exception) {}
        thread?.quitSafely(); thread = null; camHandler = null
    }

    private companion object { const val TAG = "FacecamOverlay" }
}
