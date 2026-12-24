package com.clipforge.feature.recorder

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.clipforge.core.ui.R
import kotlin.math.abs

/**
 * Overlay windows drawn above other apps: floating control bubble, on-screen drawing layer,
 * countdown number and watermark. Plain Views are used so the controller works from a Service.
 *
 * The control bubble can use FLAG_SECURE: SurfaceFlinger then excludes it from non-secure capture
 * displays (MediaProjection). Watermark and on-screen drawings intentionally remain non-secure so
 * they appear in videos.
 */
class OverlayController(
    private val ctx: Context,
    private val cb: Callbacks,
    private val privacyInRecording: Boolean = true,
    private val autoFadeMs: Long = 5_000L,
) {
    interface Callbacks {
        fun onTogglePause()
        fun onStop()
        fun onMarker()
        fun onSaveReplay()
        fun onHideControls()
        fun onFacecamFailure()
    }

    private val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val density = ctx.resources.displayMetrics.density
    private fun dp(v: Int) = (v * density).toInt()
    private val displayManager = ctx.getSystemService(Context.DISPLAY_SERVICE) as android.hardware.display.DisplayManager
    private val displayListener = object : android.hardware.display.DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) {}
        override fun onDisplayRemoved(displayId: Int) {}
        override fun onDisplayChanged(displayId: Int) { mainHandler.post { clampToDisplay() } }
    }
    private var displayRegistered = false

    private fun registerDisplay() {
        if (!displayRegistered) {
            runCatching { displayManager.registerDisplayListener(displayListener, mainHandler) }
            displayRegistered = true
        }
    }

    private fun clampToDisplay() {
        val dm = android.util.DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(dm)
        val p = bubbleParams ?: return
        val b = bubble ?: return
        p.x = p.x.coerceIn(0, (dm.widthPixels - dp(56)).coerceAtLeast(0))
        p.y = p.y.coerceIn(0, (dm.heightPixels - dp(56)).coerceAtLeast(0))
        runCatching { wm.updateViewLayout(b, p) }
    }

    private var bubble: LinearLayout? = null
    private var bubbleParams: WindowManager.LayoutParams? = null
    private var panel: LinearLayout? = null
    private var pauseButton: ImageButton? = null
    private var drawExtras: List<View> = emptyList()
    private var colorButton: ImageButton? = null
    private var countdown: TextView? = null
    private var watermark: TextView? = null
    private var drawView: DrawView? = null
    private var drawParams: WindowManager.LayoutParams? = null
    private var facecam: FacecamOverlay? = null

    private val fadeRunnable = Runnable {
        bubble?.let { b -> b.animate().alpha(FADED_ALPHA).setDuration(350).start() }
    }

    private fun params(w: Int, h: Int, flags: Int) =
        WindowManager.LayoutParams(w, h, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, flags, PixelFormat.TRANSLUCENT)

    private fun safeAdd(v: View, p: WindowManager.LayoutParams): Boolean = try {
        wm.addView(v, p); true
    } catch (e: Exception) {
        Log.w(TAG, "overlay add failed: ${e.message}"); false
    }

    private fun safeRemove(v: View?) { if (v != null) try { wm.removeView(v) } catch (_: Exception) {} }

    fun showCountdown(n: Int) {
        val tv = countdown ?: TextView(ctx).apply {
            textSize = 120f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
            setShadowLayer(14f, 0f, 0f, Color.BLACK); typeface = android.graphics.Typeface.DEFAULT_BOLD
            val p = params(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, NOT_TOUCH)
            if (safeAdd(this, p)) countdown = this
        }
        tv.text = n.toString()
    }

    fun hideCountdown() { safeRemove(countdown); countdown = null }

    fun showWatermark(text: String) {
        if (watermark != null) return
        val tv = TextView(ctx).apply {
            this.text = text; textSize = 16f; setTextColor(Color.WHITE); alpha = 0.62f
            setShadowLayer(4f, 1f, 1f, Color.BLACK); setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        val p = params(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, NOT_TOUCH).apply { gravity = Gravity.BOTTOM or Gravity.END }
        if (safeAdd(tv, p)) watermark = tv
    }

    fun showBubble(hasReplay: Boolean, canPause: Boolean) {
        if (bubble != null) return
        mainHandler.removeCallbacks(fadeRunnable)
        registerDisplay()

        val dv = DrawView(ctx)
        val dp0 = params(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, NOT_TOUCH)
        if (safeAdd(dv, dp0)) { drawView = dv; drawParams = dp0 }

        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = rounded(Color.argb(232, 23, 23, 36), 28)
            setPadding(dp(4), dp(4), dp(4), dp(4))
            elevation = dp(6).toFloat()
        }
        val handle = ImageView(ctx).apply {
            setImageResource(R.drawable.cf_logo_mark)
            background = circle(Color.argb(255, 52, 45, 78)); setPadding(dp(5), dp(5), dp(5), dp(5))
            contentDescription = ctx.getString(R.string.overlay_handle_description)
        }
        root.addView(handle, LinearLayout.LayoutParams(dp(48), dp(48)))

        val pnl = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; visibility = View.GONE; setPadding(dp(4), 0, 0, 0) }
        fun actionBtn(icon: Int, desc: Int, onClick: () -> Unit): ImageButton {
            val b = button(icon, desc) { onActivity(); onClick() }
            pnl.addView(b)
            return b
        }
        if (canPause) {
            pauseButton = actionBtn(R.drawable.cf_ic_pause, R.string.action_pause) { cb.onTogglePause() }
            actionBtn(R.drawable.cf_ic_stop, R.string.action_stop) { cb.onStop() }
            actionBtn(R.drawable.cf_ic_flag, R.string.action_marker) { cb.onMarker() }
        } else {
            pauseButton = null
            actionBtn(R.drawable.cf_ic_stop, R.string.action_stop) { cb.onStop() }
        }
        if (hasReplay) actionBtn(R.drawable.cf_ic_replay, R.string.action_save_replay_short) { cb.onSaveReplay() }
        actionBtn(R.drawable.cf_ic_brush, R.string.action_draw) { onActivity(); toggleDrawing() }
        val color = button(R.drawable.cf_ic_record, R.string.action_draw_color) { onActivity(); dv.cycleColor(); updateColorButton() }.apply { visibility = View.GONE }
        val clear = button(R.drawable.cf_ic_close, R.string.action_draw_clear) { onActivity(); dv.clear() }.apply { visibility = View.GONE }
        colorButton = color; drawExtras = listOf(color, clear)
        pnl.addView(color); pnl.addView(clear)
        actionBtn(R.drawable.cf_ic_hide, R.string.overlay_hide_controls) { cb.onHideControls() }
        root.addView(pnl)
        panel = pnl; updateColorButton()

        var flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        if (privacyInRecording) flags = flags or WindowManager.LayoutParams.FLAG_SECURE
        val p = params(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, flags)
            .apply { gravity = Gravity.TOP or Gravity.START; x = dp(8); y = dp(160) }
        handle.setOnTouchListener(DragListener(p, root) {
            val show = pnl.visibility != View.VISIBLE
            pnl.visibility = if (show) View.VISIBLE else View.GONE
            handle.background = circle(if (show) Color.rgb(91, 62, 230) else Color.rgb(52, 45, 78))
            onActivity()
        })
        if (safeAdd(root, p)) { bubble = root; bubbleParams = p; scheduleFade() } else {
            safeRemove(dv); drawView = null
        }
    }

    /** Hides the floating bubble and touch-draw layer. Restore is always available from notification. */
    fun hideBubble() {
        mainHandler.removeCallbacks(fadeRunnable)
        bubble?.animate()?.cancel()
        safeRemove(bubble); safeRemove(drawView)
        bubble = null; bubbleParams = null; panel = null; pauseButton = null
        drawView = null; drawParams = null; colorButton = null; drawExtras = emptyList()
    }

    fun setPaused(paused: Boolean) {
        pauseButton?.setImageResource(if (paused) R.drawable.cf_ic_play else R.drawable.cf_ic_pause)
        pauseButton?.contentDescription = ctx.getString(if (paused) R.string.action_resume else R.string.action_pause)
    }

    private fun onActivity() {
        bubble?.let { b ->
            b.animate().cancel()
            b.alpha = 1f
            scheduleFade()
        }
    }

    private fun scheduleFade() {
        mainHandler.removeCallbacks(fadeRunnable)
        if (autoFadeMs > 0L && bubble != null) mainHandler.postDelayed(fadeRunnable, autoFadeMs)
    }

    private fun toggleDrawing() {
        val dv = drawView ?: return
        val p = drawParams ?: return
        dv.enabledForDrawing = !dv.enabledForDrawing
        p.flags = if (dv.enabledForDrawing) DRAW_TOUCH else NOT_TOUCH
        try { wm.updateViewLayout(dv, p) } catch (_: Exception) {}
        drawExtras.forEach { it.visibility = if (dv.enabledForDrawing) View.VISIBLE else View.GONE }
    }

    private fun updateColorButton() { colorButton?.setColorFilter(drawView?.color ?: Color.RED) }

    private fun circle(color: Int) = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color) }
    private fun rounded(color: Int, radiusDp: Int) = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE; setColor(color); cornerRadius = dp(radiusDp).toFloat()
    }

    private fun button(icon: Int, desc: Int, onClick: () -> Unit) = ImageButton(ctx).apply {
        setImageResource(icon); setColorFilter(Color.WHITE)
        background = rounded(Color.argb(20, 255, 255, 255), 24)
        setPadding(dp(11), dp(11), dp(11), dp(11)); contentDescription = ctx.getString(desc)
        layoutParams = LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginStart = dp(2) }
        setOnClickListener { onClick() }
    }

    fun showFacecam(sizeLevel: Int, front: Boolean) {
        removeFacecam()
        val f = FacecamOverlay(ctx, sizeLevel, front) { removeFacecam(); cb.onFacecamFailure() }
        if (f.start()) facecam = f else { f.release(); cb.onFacecamFailure() }
    }

    fun removeFacecam() {
        facecam?.release(); facecam = null
    }

    fun release() {
        removeFacecam()
        hideBubble()
        mainHandler.removeCallbacks(fadeRunnable)
        if (displayRegistered) {
            runCatching { displayManager.unregisterDisplayListener(displayListener) }
            displayRegistered = false
        }
        safeRemove(countdown); safeRemove(watermark)
        countdown = null; watermark = null
    }

    private inner class DragListener(private val p: WindowManager.LayoutParams, private val v: View, private val onTap: () -> Unit) : View.OnTouchListener {
        private var startX = 0; private var startY = 0; private var touchX = 0f; private var touchY = 0f; private var moved = false
        override fun onTouch(view: View, e: MotionEvent): Boolean {
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    startX = p.x; startY = p.y; touchX = e.rawX; touchY = e.rawY; moved = false; onActivity()
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - touchX; val dy = e.rawY - touchY
                    if (abs(dx) > dp(6) || abs(dy) > dp(6)) moved = true
                    if (moved) {
                        val maxX = (ctx.resources.displayMetrics.widthPixels - dp(56)).coerceAtLeast(0)
                        val maxY = (ctx.resources.displayMetrics.heightPixels - dp(56)).coerceAtLeast(0)
                        p.x = (startX + dx.toInt()).coerceIn(-dp(4), maxX)
                        p.y = (startY + dy.toInt()).coerceIn(0, maxY)
                        try { wm.updateViewLayout(v, p) } catch (_: Exception) {}
                        onActivity()
                    }
                }
                MotionEvent.ACTION_UP -> {
                    view.performClick()
                    if (!moved) onTap()
                    onActivity()
                }
                MotionEvent.ACTION_CANCEL -> onActivity()
            }
            return true
        }
    }

    private class DrawView(ctx: Context) : View(ctx) {
        private class Stroke(val path: Path, val paint: Paint)
        private val strokes = ArrayList<Stroke>()
        private val palette = intArrayOf(Color.RED, Color.YELLOW, Color.GREEN, Color.WHITE, Color.CYAN)
        private var idx = 0
        var enabledForDrawing = false
        val color: Int get() = palette[idx]
        private var current: Stroke? = null

        fun cycleColor() { idx = (idx + 1) % palette.size; invalidate() }
        fun clear() { strokes.clear(); invalidate() }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (!enabledForDrawing) return false
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    val s = Stroke(Path().apply { moveTo(e.x, e.y) }, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = this@DrawView.color; style = Paint.Style.STROKE; strokeWidth = 14f
                        strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
                    })
                    strokes.add(s); current = s
                }
                MotionEvent.ACTION_MOVE -> current?.path?.lineTo(e.x, e.y)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { current?.path?.lineTo(e.x, e.y); current = null; performClick() }
            }
            invalidate()
            return true
        }

        override fun performClick(): Boolean = super.performClick()
        override fun onDraw(canvas: Canvas) { strokes.forEach { canvas.drawPath(it.path, it.paint) } }
    }

    private companion object {
        const val TAG = "OverlayController"
        const val FADED_ALPHA = 0.24f
        const val NOT_TOUCH = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        const val DRAW_TOUCH = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
    }
}
