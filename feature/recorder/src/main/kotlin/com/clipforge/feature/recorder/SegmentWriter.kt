package com.clipforge.feature.recorder

import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaMuxer
import android.util.Log
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * Writes encoded samples to one or more MP4 files on its own thread.
 *
 * Crash safety: an MP4 is only playable once its index is written at the end, so a crash would lose the
 * file being written. To bound the loss, recordings can be split into segments (auto split), and a
 * `<name>.recording` journal file exists while a segment is open so the next launch can detect and clean
 * up damaged leftovers (see [RecordingRecovery]).
 */
class SegmentWriter(
    private val dir: File,
    private val baseName: String,
    private val clock: PauseClock,
    private val splitMinutes: Int,
    private var hasAudio: Boolean,
    private val onDropPressure: () -> Unit,
    private val onError: (String) -> Unit,
) : SampleSink {

    private val queue = LinkedBlockingQueue<EncodedSample>(QUEUE_CAPACITY)
    private val guard = DropGuard()
    private val pendingMarkers = ArrayList<Long>()
    private val finished = ArrayList<File>()
    @Volatile private var totalMarkers = 0

    @Volatile private var videoFormat: MediaFormat? = null
    @Volatile private var audioFormat: MediaFormat? = null
    @Volatile private var running = true
    @Volatile private var resyncAfterDrop = false
    @Volatile var droppedSamples = 0; private set

    private var muxer: MediaMuxer? = null
    private var videoTrack = -1
    private var audioTrack = -1
    private var segmentFile: File? = null
    private var journal: File? = null
    private var segmentOriginUs = 0L
    private var segmentBytes = 0L
    private var lastVideoUs = -1L
    private var lastAudioUs = -1L
    private var lastAdjUs = 0L
    private var segmentIndex = 0
    private var waitKey = true
    private val thread = Thread({ loop() }, "cf-writer").apply { priority = Thread.NORM_PRIORITY + 1 }

    fun begin() = thread.start()

    val markerCount: Int get() = totalMarkers

    /** Marks "now" as a highlight; stored as time within the segment that is being written. */
    fun addMarker() {
        val adjustedUs = clock.adjust(System.nanoTime() / 1000)
        synchronized(pendingMarkers) {
            pendingMarkers.add(adjustedUs)
            totalMarkers++
        }
    }

    override fun onFormat(track: Int, format: MediaFormat) {
        if (track == EncodedSample.VIDEO) videoFormat = format else audioFormat = format
    }

    override fun onSample(sample: EncodedSample) {
        if (!running) return
        if (resyncAfterDrop) {
            // After an overflow, resume on the next video keyframe and drop audio from the gap too.
            if (sample.track == EncodedSample.VIDEO && sample.isKey) resyncAfterDrop = false
            else { droppedSamples++; return }
        }
        if (!queue.offer(sample)) {
            droppedSamples++
            if (sample.track == EncodedSample.VIDEO) resyncAfterDrop = true
            if (guard.onDropped(System.currentTimeMillis())) onDropPressure()
        }
    }

    /** Flushes the queue, closes the current file and returns every finished segment. */
    fun finish(): List<File> {
        running = false
        thread.join(15_000)
        return synchronized(finished) { finished.toList() }
    }

    private fun loop() {
        try {
            while (running || queue.isNotEmpty()) {
                val s = queue.poll(200, TimeUnit.MILLISECONDS) ?: continue
                handle(s)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Writer failed", e)
            running = false
            onError(e.message ?: e.javaClass.simpleName)
        } finally {
            closeSegment()
        }
    }

    private fun handle(s: EncodedSample) {
        if (clock.isPaused) return
        if (clock.consumeResumed()) waitKey = true
        if (waitKey) {
            if (s.track == EncodedSample.VIDEO && s.isKey) waitKey = false else return
        }
        val adj = clock.adjust(s.ptsUs)
        if (muxer == null) {
            if (!(s.track == EncodedSample.VIDEO && s.isKey)) return
            if (!openSegment(adj)) return
        } else if (s.track == EncodedSample.VIDEO && s.isKey &&
            SegmentPlanner.shouldSplit(adj - segmentOriginUs, segmentBytes, splitMinutes)
        ) {
            closeSegment()
            if (!openSegment(adj)) return
        }
        var rel = adj - segmentOriginUs
        if (rel < 0) return
        val m = muxer ?: return
        if (s.track == EncodedSample.VIDEO) { if (rel <= lastVideoUs) rel = lastVideoUs + 1; lastVideoUs = rel }
        else {
            if (audioTrack < 0) return // audio format arrived after the video-only fallback timeout
            if (rel <= lastAudioUs) rel = lastAudioUs + 1; lastAudioUs = rel
        }
        lastAdjUs = adj
        val info = MediaCodec.BufferInfo().apply {
            set(0, s.data.size, rel, if (s.isKey && s.track == EncodedSample.VIDEO) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
        }
        m.writeSampleData(if (s.track == EncodedSample.VIDEO) videoTrack else audioTrack, ByteBuffer.wrap(s.data), info)
        segmentBytes += s.data.size
    }

    private fun openSegment(originUs: Long): Boolean {
        val vf = videoFormat ?: return false
        if (hasAudio && audioFormat == null) {
            // The AAC encoder publishes its format a few milliseconds after the first video frame.
            val deadline = System.nanoTime() + 1_500_000_000L
            while (audioFormat == null && System.nanoTime() < deadline) Thread.sleep(10)
            if (audioFormat == null) { Log.w(TAG, "No audio format; recording video only"); hasAudio = false }
        }
        segmentIndex++
        val name = if (segmentIndex == 1) "$baseName.mp4" else "${baseName}_part$segmentIndex.mp4"
        val file = File(dir, name)
        val j = File(dir, "$name.recording")
        try {
            j.createNewFile()
            val mx = MediaMuxer(file.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            videoTrack = mx.addTrack(vf)
            audioTrack = if (hasAudio) mx.addTrack(audioFormat!!) else -1
            mx.start()
            muxer = mx
        } catch (e: Exception) {
            j.delete(); file.delete()
            throw e
        }
        segmentFile = file; journal = j
        segmentOriginUs = originUs; segmentBytes = 0; lastVideoUs = -1; lastAudioUs = -1
        return true
    }

    private fun closeSegment() {
        val m = muxer ?: return
        val file = segmentFile
        var ok = true
        try { m.stop() } catch (e: Exception) { ok = false; Log.w(TAG, "Muxer stop failed (probably empty file)", e) }
        try { m.release() } catch (_: Exception) {}
        muxer = null
        if (file != null) {
            if (ok && file.length() > 0) {
                writeMarkers(file)
                synchronized(finished) { finished.add(file) }
            } else file.delete()
        }
        journal?.delete()
        journal = null; segmentFile = null
    }

    private fun writeMarkers(file: File) {
        val endRelUs = maxOf(lastVideoUs, lastAudioUs, lastAdjUs - segmentOriginUs, 0L)
        val pending = synchronized(pendingMarkers) {
            val snapshot = pendingMarkers.toList()
            pendingMarkers.clear()
            snapshot
        }
        val endMs = endRelUs / 1000
        val inSeg = pending
            .map { ((it - segmentOriginUs).coerceAtLeast(0L) / 1000L).coerceAtMost(endMs) }
            .distinct()
            .sorted()
        if (inSeg.isEmpty()) return
        try {
            File(file.path + ".markers.json").writeText("""{"markersMs":[${inSeg.joinToString(",")}]}""")
        } catch (e: Exception) {
            Log.w(TAG, "Could not write markers", e)
        }
    }

    private companion object {
        const val TAG = "SegmentWriter"
        const val QUEUE_CAPACITY = 180
    }
}
