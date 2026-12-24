package com.clipforge.feature.editor

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.common.audio.SpeedProvider
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.Brightness
import androidx.media3.effect.Contrast
import androidx.media3.effect.HslAdjustment
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.OverlaySettings
import androidx.media3.effect.Presentation
import androidx.media3.effect.RgbAdjustment
import androidx.media3.effect.RgbFilter
import androidx.media3.effect.ScaleAndRotateTransformation
import androidx.media3.effect.TextureOverlay
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class ExportQuality(val bitsPerPixel: Double) { SMALL(0.06), BALANCED(0.10), HIGH(0.16) }

data class ExportOptions(val shortSide: Int = 1080, val quality: ExportQuality = ExportQuality.BALANCED)

/** Pure planning helpers (unit-tested). */
object ExportPlanning {
    private fun even(v: Double) = max(2, (v.roundToInt() / 2) * 2)

    /** Output frame size; [shortSide] is the shorter edge, e.g. 1080 gives 1920x1080 or 1080x1920. */
    fun frameSize(p: Project, shortSide: Int): Pair<Int, Int> {
        val first = p.clips.firstOrNull()
        val srcRatio = if (first != null && first.width > 0 && first.height > 0) first.width.toFloat() / first.height else 16f / 9f
        val ratio = p.aspect.ratio ?: srcRatio
        return if (ratio >= 1f) even(shortSide * ratio.toDouble()) to even(shortSide.toDouble())
        else even(shortSide.toDouble()) to even(shortSide / ratio.toDouble())
    }

    fun bitrateKbps(w: Int, h: Int, q: ExportQuality): Int = ((w.toLong() * h * 30 * q.bitsPerPixel) / 1000).toInt().coerceIn(500, 40_000)

    fun estimatedBytes(durationMs: Long, w: Int, h: Int, q: ExportQuality): Long =
        (bitrateKbps(w, h, q) + 128L) * 1000 / 8 * durationMs / 1000
}

@UnstableApi
object FilterEffects {
    fun forProject(p: Project): List<Effect> {
        val out = mutableListOf<Effect>()
        when (p.filter) {
            FilterPreset.NONE -> {}
            FilterPreset.BW -> out += RgbFilter.createGrayscaleFilter()
            FilterPreset.SEPIA -> { out += RgbFilter.createGrayscaleFilter(); out += RgbAdjustment.Builder().setRedScale(1.18f).setGreenScale(1.0f).setBlueScale(0.7f).build() }
            FilterPreset.WARM -> out += RgbAdjustment.Builder().setRedScale(1.12f).setBlueScale(0.88f).build()
            FilterPreset.COOL -> out += RgbAdjustment.Builder().setRedScale(0.88f).setBlueScale(1.12f).build()
            FilterPreset.VIVID -> { out += HslAdjustment.Builder().adjustSaturation(35f).build(); out += Contrast(0.1f) }
            FilterPreset.FADED -> { out += Contrast(-0.2f); out += Brightness(0.06f); out += HslAdjustment.Builder().adjustSaturation(-20f).build() }
        }
        val a = p.adjust
        if (a.brightness != 0f) out += Brightness(a.brightness.coerceIn(-1f, 1f))
        if (a.contrast != 0f) out += Contrast(a.contrast.coerceIn(-1f, 1f))
        if (a.saturation != 0f) out += HslAdjustment.Builder().adjustSaturation((a.saturation * 100f).coerceIn(-100f, 100f)).build()
        if (a.warmth != 0f) out += RgbAdjustment.Builder().setRedScale(1f + a.warmth * 0.2f).setBlueScale(1f - a.warmth * 0.2f).build()
        return out
    }
}

/** Draws text/sticker/caption overlays into a transparent frame-sized bitmap. */
object OverlayPainter {
    fun draw(items: List<OverlayItem>, w: Int, h: Int): Bitmap {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        drawInto(items, w, h, bmp)
        return bmp
    }

    /** Draws into an existing bitmap after clearing it, so repeated overlay changes do not allocate new bitmaps. */
    fun drawInto(items: List<OverlayItem>, w: Int, h: Int, bmp: Bitmap) {
        bmp.eraseColor(0)
        val canvas = Canvas(bmp)
        for (o in items) {
            val px = (o.size * h).coerceAtLeast(12f)
            val fill = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = px; color = o.colorArgb; typeface = Typeface.DEFAULT_BOLD }
            val maxW = (w * 0.9f).toInt()
            val desired = Layout.getDesiredWidth(o.text, fill).let { widest(o.text, fill) }
            val width = min(maxW, desired.toInt() + 2).coerceAtLeast(1)
            val layout = StaticLayout.Builder.obtain(o.text, 0, o.text.length, fill, width).setAlignment(Layout.Alignment.ALIGN_CENTER).build()
            canvas.save()
            canvas.translate(o.x * w - layout.width / 2f, o.y * h - layout.height / 2f)
            if (o.kind == OverlayKind.CAPTION) {
                val pad = px * 0.35f
                canvas.drawRoundRect(-pad, -pad / 2, layout.width + pad, layout.height + pad / 2, pad, pad, Paint().apply { color = 0xB3000000.toInt() })
            } else if (o.kind == OverlayKind.TEXT) {
                val stroke = TextPaint(fill).apply { style = Paint.Style.STROKE; strokeWidth = px * 0.12f; color = 0xFF000000.toInt() }
                StaticLayout.Builder.obtain(o.text, 0, o.text.length, stroke, width).setAlignment(Layout.Alignment.ALIGN_CENTER).build().draw(canvas)
            }
            layout.draw(canvas)
            canvas.restore()
        }
    }

    private fun widest(text: String, paint: TextPaint) = text.split("\n").maxOf { Layout.getDesiredWidth(it, paint) }
}

@UnstableApi
private class TimelineTextOverlay(private val items: List<OverlayItem>, private val w: Int, private val h: Int) : BitmapOverlay() {
    private var key = ""
    private var bmp: Bitmap? = null
    override fun getBitmap(presentationTimeUs: Long): Bitmap {
        val t = presentationTimeUs / 1000
        val active = items.filter { t >= it.startMs && t < it.endMs }
        val k = active.joinToString(",") { it.id }
        val cached = bmp ?: Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { bmp = it }
        if (k != key) {
            OverlayPainter.drawInto(active, w, h, cached)
            key = k
        }
        return cached
    }
}

/** Full-frame colour whose opacity follows [FadeCurve]; used for fades and dip transitions. */
@UnstableApi
private class CoverOverlay(private val project: Project, private val w: Int, private val h: Int, color: Int) : BitmapOverlay() {
    private val bmp = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
    override fun getBitmap(presentationTimeUs: Long): Bitmap = bmp
    override fun getOverlaySettings(presentationTimeUs: Long): OverlaySettings =
        OverlaySettings.Builder().setScale(w / 16f, h / 16f).setAlphaScale(FadeCurve.coverAt(project, presentationTimeUs / 1000)).build()
}

/** 16-bit PCM gain whose value depends on the position in the stream (constant gain or fade curve). */
@UnstableApi
class TimelineGainProcessor(private val gainAtMs: (Long) -> Float) : BaseAudioProcessor() {
    private var frames = 0L
    private var sampleRate = 44100
    private var channels = 2
    private var gain = 1f

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        sampleRate = inputAudioFormat.sampleRate; channels = inputAudioFormat.channelCount
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val out = replaceOutputBuffer(inputBuffer.remaining())
        val frameBytes = 2 * channels
        while (inputBuffer.remaining() >= frameBytes) {
            if (frames % 256 == 0L) gain = gainAtMs(frames * 1000 / sampleRate)
            repeat(channels) {
                val s = inputBuffer.short
                out.putShort((s * gain).roundToInt().coerceIn(-32768, 32767).toShort())
            }
            frames++
        }
        out.flip()
    }

    override fun onFlush() { frames = 0 }
}

sealed interface ExportState {
    data object Idle : ExportState
    data class Running(val progress: Float) : ExportState
    data class Done(val file: File) : ExportState
    data class Failed(val message: String) : ExportState
}

@UnstableApi
object CompositionBuilder {
    fun build(project: Project, opts: ExportOptions, context: Context? = null): Composition {
        require(project.clips.isNotEmpty()) { "Project has no clips" }
        val (w, h) = ExportPlanning.frameSize(project, opts.shortSide)
        val total = project.totalDurationMs

        val items = project.clips.map { clipItem(it, project.voiceEffect) }
        val sequences = mutableListOf(EditedMediaItemSequence(items))
        project.audio.forEach { a -> audioSequence(a, total)?.let { sequences += it } }

        val video = mutableListOf<Effect>(Presentation.createForWidthAndHeight(w, h, Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP))
        video += FilterEffects.forProject(project)
        if (context != null) video += VisualEffectFactory.customEffects(context, project)
        val overlays = mutableListOf<TextureOverlay>()
        if (project.overlays.isNotEmpty()) overlays += TimelineTextOverlay(project.overlays, w, h)
        val fades = FadeCurve.hasAnyFade(project)
        if (fades) overlays += CoverOverlay(project, w, h, if (project.transition == TransitionStyle.DIP_WHITE) 0xFFFFFFFF.toInt() else 0xFF000000.toInt())
        if (overlays.isNotEmpty()) video += OverlayEffect(overlays)

        val audio = mutableListOf<AudioProcessor>()
        if (fades) audio += TimelineGainProcessor { t -> 1f - FadeCurve.coverAt(project, t) }
        if (project.denoiseAudio) audio += VoiceDenoiseProcessor()

        return Composition.Builder(sequences)
            .setEffects(Effects(audio, video))
            .experimentalSetForceAudioTrack(true)
            .build()
    }

    private fun clipItem(c: Clip, voice: VoiceEffect): EditedMediaItem {
        val mediaItem = if (c.isImage) MediaItem.fromUri(c.uri) else MediaItem.Builder().setUri(c.uri)
            .setClippingConfiguration(MediaItem.ClippingConfiguration.Builder().setStartPositionMs(c.inMs).setEndPositionMs(c.outMs).build()).build()
        val audio = mutableListOf<AudioProcessor>()
        val video = mutableListOf<Effect>()
        if (!c.isImage) {
            if (c.speed != 1f) {
                val provider = object : SpeedProvider {
                    override fun getSpeed(timeUs: Long) = c.speed
                    override fun getNextSpeedChangeTimeUs(timeUs: Long) = C.TIME_UNSET
                }
                val pair = Effects.createExperimentalSpeedChangingEffect(provider)
                audio += pair.first; video += pair.second
            }
            if (voice != VoiceEffect.NONE) audio += SonicAudioProcessor().apply { setPitch(voice.pitch) }
            val g = if (c.muted) 0f else c.volume.coerceIn(0f, 2f)
            if (g != 1f) audio += TimelineGainProcessor { g }
        }
        if (c.zoom != 1f) video += ScaleAndRotateTransformation.Builder().setScale(c.zoom, c.zoom).build()
        val b = EditedMediaItem.Builder(mediaItem).setEffects(Effects(audio, video))
        if (c.isImage) b.setDurationUs(c.durationMs * 1000).setFrameRate(30)
        return b.build()
    }

    private fun audioSequence(a: AudioItem, totalMs: Long): EditedMediaItemSequence? {
        val len = min(a.durationMs, totalMs - a.startMs)
        if (len < 100) return null
        val mi = MediaItem.Builder().setUri(a.uri)
            .setClippingConfiguration(MediaItem.ClippingConfiguration.Builder().setEndPositionMs(len).build()).build()
        val gain = a.volume.coerceIn(0f, 2f)
        val item = EditedMediaItem.Builder(mi).setRemoveVideo(true)
            .setEffects(Effects(listOf(TimelineGainProcessor { gain }), emptyList())).build()
        val b = EditedMediaItemSequence.Builder()
        if (a.startMs > 0) b.addGap(a.startMs * 1000)
        b.addItem(item)
        return b.build()
    }
}

/** Runs one export at a time. Must be created and used on the main thread (Transformer requirement). */
@UnstableApi
class ExportRunner(private val context: Context) {
    private var transformer: Transformer? = null
    private val handler = Handler(Looper.getMainLooper())
    private var polling = false
    private var generation = 0
    private var activeOut: File? = null

    fun start(project: Project, opts: ExportOptions, out: File, onState: (ExportState) -> Unit) {
        cancel()
        val gen = generation
        try {
            val composition = CompositionBuilder.build(project, opts, context)
            val (w, h) = ExportPlanning.frameSize(project, opts.shortSide)
            val encoder = DefaultEncoderFactory.Builder(context)
                .setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(ExportPlanning.bitrateKbps(w, h, opts.quality) * 1000).build())
                .build()
            val t = Transformer.Builder(context)
                .setVideoMimeType(MimeTypes.VIDEO_H264)
                .setAudioMimeType(MimeTypes.AUDIO_AAC)
                .setEncoderFactory(encoder)
                .addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                        if (gen != generation) return
                        polling = false; transformer = null; if (activeOut == out) activeOut = null; onState(ExportState.Done(out))
                    }
                    override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                        // A cancelled/stale transformer must never delete a path that a newer export may own.
                        if (gen != generation) return
                        polling = false; transformer = null; if (activeOut == out) activeOut = null
                        out.delete()
                        onState(ExportState.Failed(exportException.message ?: "export failed (${exportException.errorCodeName})"))
                    }
                })
                .build()
            transformer = t
            activeOut = out
            out.parentFile?.mkdirs()
            t.start(composition, out.absolutePath)
            onState(ExportState.Running(0f))
            polling = true
            val holder = ProgressHolder()
            handler.post(object : Runnable {
                override fun run() {
                    val tr = transformer ?: return
                    if (!polling || gen != generation) return
                    if (tr.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) onState(ExportState.Running(holder.progress / 100f))
                    handler.postDelayed(this, 300)
                }
            })
        } catch (e: Exception) {
            if (gen == generation) {
                polling = false; transformer = null
                if (activeOut == out) activeOut = null
                runCatching { out.delete() }
                onState(ExportState.Failed(e.message ?: e.javaClass.simpleName))
            }
        }
    }

    fun cancel() {
        polling = false
        generation++
        val t = transformer
        transformer = null
        t?.cancel()
        val own = activeOut
        activeOut = null
        own?.let { f -> runCatching { f.delete() } }
    }
}
