package com.clipforge.feature.creator

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.net.Uri
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

object DesignRenderer {
    /** Renders [d] at [outW] pixels wide (height follows the canvas ratio). */
    fun render(d: Design, outW: Int, loader: (String, Int) -> Bitmap?): Bitmap {
        val w = outW
        val h = (d.height * (outW / d.width.toFloat())).roundToInt()
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val bg = Paint().apply { shader = LinearGradient(0f, 0f, 0f, h.toFloat(), d.bgTop, d.bgBottom, Shader.TileMode.CLAMP) }
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), bg)
        for (l in d.layers) {
            c.save()
            c.translate(l.cx * w, l.cy * h)
            c.rotate(l.rotation)
            when (l.type) {
                LayerType.RECT -> {
                    val r = RectF(-l.w * w / 2, -l.h * h / 2, l.w * w / 2, l.h * h / 2)
                    val rad = l.corner * min(r.width(), r.height())
                    c.drawRoundRect(r, rad, rad, fill(l))
                }
                LayerType.OVAL -> c.drawOval(RectF(-l.w * w / 2, -l.h * h / 2, l.w * w / 2, l.h * h / 2), fill(l))
                LayerType.EMOJI -> {
                    val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = l.size * h; alpha = (l.alpha * 255).toInt() }
                    val fm = p.fontMetrics
                    c.drawText(l.text, -p.measureText(l.text) / 2, -(fm.ascent + fm.descent) / 2, p)
                }
                LayerType.TEXT -> drawText(c, l, w, h)
                LayerType.IMAGE -> {
                    val bw = (l.w * w).toInt().coerceAtLeast(1); val bh = (l.h * h).toInt().coerceAtLeast(1)
                    loader(l.uri, max(bw, bh))?.let { src ->
                        val s = max(bw / src.width.toFloat(), bh / src.height.toFloat())
                        c.save(); c.clipRect(-bw / 2f, -bh / 2f, bw / 2f, bh / 2f)
                        val dw = src.width * s; val dh = src.height * s
                        c.drawBitmap(src, null, RectF(-dw / 2, -dh / 2, dw / 2, dh / 2), Paint(Paint.FILTER_BITMAP_FLAG).apply { alpha = (l.alpha * 255).toInt() })
                        c.restore()
                    }
                }
            }
            c.restore()
        }
        return bmp
    }

    private fun fill(l: Layer) = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = l.color; alpha = (Color.alpha(l.color) * l.alpha).toInt() }

    private fun drawText(c: Canvas, l: Layer, w: Int, h: Int) {
        if (l.text.isEmpty()) return
        val px = (l.size * h).coerceAtLeast(8f)
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = px; color = l.color; alpha = (Color.alpha(l.color) * l.alpha).toInt(); typeface = Typeface.DEFAULT_BOLD }
        val widest = l.text.split("\n").maxOf { Layout.getDesiredWidth(it, paint) }
        val width = min((w * 0.95f).toInt(), widest.toInt() + 2).coerceAtLeast(1)
        fun layout(p: TextPaint) = StaticLayout.Builder.obtain(l.text, 0, l.text.length, p, width).setAlignment(Layout.Alignment.ALIGN_CENTER).build()
        val main = layout(paint)
        c.translate(-main.width / 2f, -main.height / 2f)
        if (l.strokeWidth > 0f) {
            val stroke = TextPaint(paint).apply { style = Paint.Style.STROKE; strokeWidth = px * l.strokeWidth; color = l.strokeColor; strokeJoin = Paint.Join.ROUND }
            layout(stroke).draw(c)
        }
        main.draw(c)
    }

    /** Decodes an image from a content/file URI at roughly [maxPx], off the main thread by the caller. */
    fun loadBitmap(context: Context, uri: String, maxPx: Int): Bitmap? = try {
        val u = Uri.parse(uri)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(u)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= maxPx && bounds.outHeight / (sample * 2) >= maxPx) sample *= 2
        context.contentResolver.openInputStream(u)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) }
    } catch (e: Exception) { null }
}
