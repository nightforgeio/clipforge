package com.clipforge.feature.recorder

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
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
import androidx.core.content.ContextCompat
import com.clipforge.core.ui.R
import kotlin.math.abs

/**
 * Overlay windows drawn above other apps: floating control bubble, on-screen drawing layer,
 * countdown number and watermark. Everything here is plain Views (no Compose in a Service window).
 * Note: overlay windows are part of the captured screen, so the drawing layer and watermark appear in videos.
 */
class OverlayController(private val ctx: Context, private val cb: Callbacks) {
    interface Callbacks {
        fun onTogglePause()
        fun onStop()
        fun onMarker()
        fun onSaveReplay()
    }

    private val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val density = ctx.resources.displayMetrics.density
    private fun dp(v: Int) = (v * density).toInt()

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
            setShadowLayer(12f, 0f, 0f, Color.BLACK); typeface = android.graphics.Typeface.DEFAULT_BOLD
            val p = params(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, NOT_TOUCH)
            if (safeAdd(this, p)) countdown = this
        }
        tv.text = n.toString()
    }

    fun hideCountdown() { safeRemove(countdown); countdown = null }

    fun showWatermark(text: String) {
        if (watermark != null) return
        val tv = TextView(ctx).apply {
            this.text = text; textSize = 16f; setTextColor(Color.WHITE); alpha = 0.55f
            setShadowLayer(4f, 1f, 1f, Color.BLACK); setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        val p = params(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, NOT_TOUCH).apply { gravity = Gravity.BOTTOM or Gravity.END }
        if (safeAdd(tv, p)) watermark = tv
    }

    fun showBubble(hasReplay: Boolean, canPause: Boolean) {
        if (bubble != null) return
        // Drawing layer sits below the bubble so the bubble always stays reachable.
        val dv = DrawView(ctx)
        val dp0 = params(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, NOT_TOUCH)
        if (safeAdd(dv, dp0)) { drawView = dv; drawParams = dp0 }

        val root = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val handle = ImageView(ctx).apply {
            setImageResource(R.drawable.cf_ic_record); setColorFilter(Color.rgb(255, 82, 82))
            background = circle(Color.argb(210, 24, 24, 36)); setPadding(dp(10), dp(10), dp(10), dp(10)); alpha = 0.6f
            contentDescription = ctx.getString(R.string.overlay_handle_description)
        }
        root.addView(handle, LinearLayout.LayoutParams(dp(52), dp(52)))

        val pnl = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; visibility = View.GONE; setPadding(dp(6), 0, 0, 0) }
        if (canPause) {
            pauseButton = button(R.drawable.cf_ic_pause, R.string.action_pause) { cb.onTogglePause() }.also { pnl.addView(it) }
            pnl.addView(button(R.drawable.cf_ic_flag, R.string.action_marker) { cb.onMarker() })
        }
        if (hasReplay) pnl.addView(button(R.drawable.cf_ic_replay, R.string.action_save_replay_short) { cb.onSaveReplay() })
        pnl.addView(button(R.drawable.cf_ic_brush, R.string.action_draw) { toggleDrawing() })
        val color = button(R.drawable.cf_ic_record, R.string.action_draw_color) { dv.cycleColor(); updateColorButton() }.apply { visibility = View.GONE }
        val clear = button(R.drawable.cf_ic_close, R.string.action_draw_clear) { dv.clear() }.apply { visibility = View.GONE }
        colorButton = color; drawExtras = listOf(color, clear)
        pnl.addView(color); pnl.addView(clear)
        pnl.addView(button(R.drawable.cf_ic_stop, R.string.action_stop) { cb.onStop() })
        root.addView(pnl)
        panel = pnl; updateColorButton()

        val p = params(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS)
            .apply { gravity = Gravity.TOP or Gravity.START; x = dp(8); y = dp(160) }
        handle.setOnTouchListener(DragListener(p, root) { pnl.visibility = if (pnl.visibility == View.VISIBLE) View.GONE else View.VISIBLE; handle.alpha = if (pnl.visibility == View.VISIBLE) 1f else 0.6f })
        if (safeAdd(root, p)) { bubble = root; bubbleParams = p }
    }

    fun setPaused(paused: Boolean) {
        pauseButton?.setImageResource(if (paused) R.drawable.cf_ic_play else R.drawable.cf_ic_pause)
        pauseButton?.contentDescription = ctx.getString(if (paused) R.string.action_resume else R.string.action_pause)
    }

    private fun toggleDrawing() {
        val dv = drawView ?: return
        val p = drawParams ?: return
        dv.enabledForDrawing = !dv.enabledForDrawing
        p.flags = if (dv.enabledForDrawing) FOCUS_NOT else NOT_TOUCH
        try { wm.updateViewLayout(dv, p) } catch (_: Exception) {}
        drawExtras.forEach { it.visibility = if (dv.enabledForDrawing) View.VISIBLE else View.GONE }
    }

    private fun updateColorButton() { colorButton?.setColorFilter(drawView?.color ?: Color.RED) }

    private fun circle(color: Int) = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color) }

    private fun button(icon: Int, desc: Int, onClick: () -> Unit) = ImageButton(ctx).apply {
        setImageResource(icon); setColorFilter(Color.WHITE); background = circle(Color.argb(210, 24, 24, 36))
        setPadding(dp(10), dp(10), dp(10), dp(10)); contentDescription = ctx.getString(desc)
        layoutParams = LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginStart = dp(6) }
        setOnClickListener { onClick() }
    }

    fun release() {
        safeRemove(bubble); safeRemove(drawView); safeRemove(countdown); safeRemove(watermark)
        bubble = null; drawView = null; countdown = null; watermark = null; panel = null
    }

    private inner class DragListener(private val p: WindowManager.LayoutParams, private val v: View, private val onTap: () -> Unit) : View.OnTouchListener {
        private var startX = 0; private var startY = 0; private var touchX = 0f; private var touchY = 0f; private var moved = false
        override fun onTouch(view: View, e: MotionEvent): Boolean {
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { startX = p.x; startY = p.y; touchX = e.rawX; touchY = e.rawY; moved = false }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - touchX; val dy = e.rawY - touchY
                    if (abs(dx) > dp(6) || abs(dy) > dp(6)) moved = true
                    if (moved) { p.x = startX + dx.toInt(); p.y = startY + dy.toInt(); try { wm.updateViewLayout(v, p) } catch (_: Exception) {} }
                }
                MotionEvent.ACTION_UP -> { if (!moved) { view.performClick(); onTap() } }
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

        fun cycleColor() { idx = (idx + 1) % palette.size }
        fun clear() { strokes.clear(); invalidate() }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (!enabledForDrawing) return false
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    val s = Stroke(Path().apply { moveTo(e.x, e.y) }, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = this@DrawView.color; style = Paint.Style.STROKE; strokeWidth = 10f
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
        const val NOT_TOUCH = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        const val FOCUS_NOT = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
    }
}
