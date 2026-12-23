package com.clipforge.feature.recorder

import android.app.ActivityManager
import android.content.Context
import android.hardware.display.DisplayManager
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import android.util.DisplayMetrics
import android.view.Display

object DeviceProbe {
    const val VIDEO_MIME = MediaFormat.MIMETYPE_VIDEO_AVC

    @Suppress("DEPRECATION")
    fun deviceInfo(context: Context): DeviceInfo {
        val dm = DisplayMetrics()
        val display = (context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager).getDisplay(Display.DEFAULT_DISPLAY)
        display.getRealMetrics(dm)
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mem = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        return DeviceInfo(dm.widthPixels, dm.heightPixels, dm.densityDpi, mem.totalMem / (1024 * 1024))
    }

    /** Prefers a hardware H.264 encoder; falls back to any encoder if the phone reports none. */
    fun selectEncoder(mime: String = VIDEO_MIME): MediaCodecInfo? {
        val all = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
            .filter { it.isEncoder && it.supportedTypes.any { t -> t.equals(mime, true) } }
        fun isHw(i: MediaCodecInfo) =
            if (Build.VERSION.SDK_INT >= 29) i.isHardwareAccelerated && !i.isSoftwareOnly
            else !(i.name.startsWith("OMX.google.") || i.name.startsWith("c2.android."))
        return all.firstOrNull { isHw(it) } ?: all.firstOrNull()
    }

    fun encoderLimits(mime: String = VIDEO_MIME): EncoderLimits {
        val caps = try { selectEncoder(mime)?.getCapabilitiesForType(mime)?.videoCapabilities } catch (e: Exception) { null }
        return object : EncoderLimits {
            override fun isSizeSupported(width: Int, height: Int) = caps?.isSizeSupported(width, height) ?: (width <= 1920 && height <= 1920)
            override fun maxFps(width: Int, height: Int): Int = try {
                caps?.getSupportedFrameRatesFor(width, height)?.upper?.toInt() ?: 30
            } catch (e: IllegalArgumentException) { 30 }
        }
    }
}
