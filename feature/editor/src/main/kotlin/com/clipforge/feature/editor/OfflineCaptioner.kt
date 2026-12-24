package com.clipforge.feature.editor

import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.annotation.RequiresApi
import com.clipforge.core.data.AppGraph
import com.clipforge.core.data.AudioExtractor
import com.clipforge.core.data.LinearResampler
import com.clipforge.core.data.mixInterleavedToMono
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.coroutineContext

enum class CaptionFailure { ANDROID_13, NO_SERVICE, MODEL_UNAVAILABLE, MIC_PERMISSION, NO_AUDIO, BUSY, GENERIC }

class CaptionException(val reason: CaptionFailure) : Exception(reason.name)

sealed interface CaptionState {
    data object Idle : CaptionState
    data class Running(val completed: Int, val total: Int) : CaptionState
    data class Done(val added: Int) : CaptionState
    data class Failed(val reason: CaptionFailure) : CaptionState
}

/** Pure caption text cleanup and timing helpers. */
object CaptionTiming {
    fun clean(text: String): String {
        val words = text.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
        val out = ArrayList<String>()
        var run = 0
        var last = ""
        for (w in words) {
            run = if (w.equals(last, ignoreCase = true)) run + 1 else 1
            last = w
            if (run <= 2) out += w
        }
        return out.joinToString(" ").trim()
    }

    fun segmentText(text: String, maxChars: Int = 38): List<String> {
        val clean = text.trim()
        if (clean.isEmpty()) return emptyList()
        val parts = ArrayList<String>()
        for (word in clean.split(Regex("\\s+"))) {
            if (word.length > maxChars) {
                var i = 0
                while (i < word.length) { parts += word.substring(i, minOf(word.length, i + maxChars)); i += maxChars }
            } else {
                val prev = parts.lastOrNull()
                if (prev != null && prev.length + 1 + word.length <= maxChars) parts[parts.lastIndex] = "$prev $word"
                else parts += word
            }
        }
        return parts
    }

    fun timed(text: String, startMs: Long, endMs: Long, maxChars: Int = 38): List<OverlayItem> {
        val safeStart = startMs.coerceAtLeast(0L)
        val safeEnd = endMs.coerceAtLeast(safeStart + 300L)
        val maxLen = if (safeEnd - safeStart < 1600L) 60 else maxChars
        val segments = segmentText(text, maxLen)
        if (segments.isEmpty()) return emptyList()
        val weights = segments.map { it.length.coerceAtLeast(6) }
        val totalWeight = weights.sum()
        val totalDuration = safeEnd - safeStart
        val minGap = minOf(150L, totalDuration / (segments.size.coerceAtLeast(1) * 2L)).coerceAtLeast(0L)
        val out = ArrayList<OverlayItem>(segments.size)
        var cursor = safeStart
        var weightBefore = 0
        for (i in segments.indices) {
            weightBefore += weights[i]
            val nextBoundary = if (i == segments.lastIndex) safeEnd
            else {
                val desired = safeStart + totalDuration * weightBefore / totalWeight
                val remaining = segments.size - i - 1
                val maxAllowed = (safeEnd - remaining * minGap).coerceAtLeast(cursor)
                desired.coerceIn(cursor, maxAllowed).coerceAtLeast(cursor)
            }
            out += OverlayItem(kind = OverlayKind.CAPTION, text = segments[i], startMs = cursor, endMs = nextBoundary)
            cursor = nextBoundary
        }
        return out
    }

    fun fromScript(script: String, startMs: Long, endMs: Long): List<OverlayItem> {
        val lines = script.replace("\r\n", "\n").lines().map { it.trim() }.filter { it.isNotBlank() }
        if (lines.isEmpty() || endMs <= startMs) return emptyList()
        val span = endMs - startMs
        return lines.mapIndexed { i, line ->
            val a = startMs + span * i / lines.size
            val b = startMs + span * (i + 1) / lines.size
            timed(line, a, b, maxChars = 80)
        }.flatten()
    }
}

/**
 * Offline captions on Android 13+ using SpeechRecognizer's on-device component and PCM file-descriptor
 * input. No model is bundled and no audio leaves the device through this app; the selected language's
 * on-device speech model must already be installed on the phone.
 */
class OfflineCaptioner(private val context: Context) {
    @Volatile private var cancelled = false
    @Volatile private var activeRecognizer: SpeechRecognizer? = null
    @Volatile private var activeReadSide: ParcelFileDescriptor? = null

    fun cancel() {
        cancelled = true
        val r = activeRecognizer
        activeRecognizer = null
        val closer = {
            runCatching { r?.cancel(); r?.destroy() }
            runCatching { activeReadSide?.close() }
            activeReadSide = null
        }
        if (Looper.myLooper() == Looper.getMainLooper()) closer() else Handler(Looper.getMainLooper()).post(closer)
        closerPfdOnly()
    }

    private fun closerPfdOnly() {
        runCatching { activeReadSide?.close() }
        activeReadSide = null
    }

    suspend fun generate(project: Project, languageTag: String, onProgress: (Int, Int) -> Unit): List<OverlayItem> {
        cancelled = false
        if (android.os.Build.VERSION.SDK_INT < 33) throw CaptionException(CaptionFailure.ANDROID_13)
        if (!SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) throw CaptionException(CaptionFailure.NO_SERVICE)
        val starts = TimelineOps.starts(project)
        val pcmFiles = ArrayList<File>()
        try {
            val chunks = ArrayList<ChunkWindow>()
            for (i in project.clips.indices) {
                coroutineContext.ensureActive()
                val clip = project.clips[i]
                if (clip.isImage) continue
                val file = try {
                    AppGraph.draftsMediaDir.mkdirs()
                    File.createTempFile("cap_${project.id}_${i}_", ".pcm", AppGraph.draftsMediaDir)
                } catch (_: Exception) { continue }
                pcmFiles.add(file)
                try {
                    decodeClipToMono16k(Uri.parse(clip.uri), clip.inMs, clip.outMs, file)
                } catch (e: CaptionException) {
                    if (e.reason == CaptionFailure.NO_AUDIO) { file.delete(); continue }
                    throw e
                }
                if (!file.isFile || file.length() < 320) { file.delete(); continue }
                val bytesPerMs = 32L // 16000 * 2 / 1000
                var offset = 0L
                val chunkBytes = 16_000L * 2L * 8L // 8 seconds
                while (offset < file.length()) {
                    coroutineContext.ensureActive()
                    val count = minOf(chunkBytes, file.length() - offset).toInt()
                    val pcmStartMs = offset / bytesPerMs
                    val pcmEndMs = (offset + count) / bytesPerMs
                    // Map source PCM position to project timeline, respecting clip speed.
                    val tStart = starts[i] + (pcmStartMs / clip.speed).toLong()
                    val tEnd = (starts[i] + (pcmEndMs / clip.speed).toLong()).coerceAtMost(tStart + ((pcmEndMs - pcmStartMs) / clip.speed).toLong() + 100L)
                    if (tEnd > tStart) chunks += ChunkWindow(file, offset, count, tStart, tEnd)
                    offset += count
                }
            }
            if (chunks.isEmpty()) throw CaptionException(CaptionFailure.NO_AUDIO)
            val out = ArrayList<OverlayItem>()
            onProgress(0, chunks.size)
            for (c in chunks.indices) {
                coroutineContext.ensureActive()
                val w = chunks[c]
                var attempt = 0
                while (true) {
                    try {
                        val text = recognizeChunk(w.file, w.byteOffset, w.byteCount, languageTag)
                        val cleaned = CaptionTiming.clean(text)
                        if (cleaned.isNotEmpty()) out += CaptionTiming.timed(cleaned, w.tStart, w.tEnd)
                        break
                    } catch (e: CaptionException) {
                        if (e.reason == CaptionFailure.BUSY && attempt < 2 && !cancelled) { attempt++; delay(1_500) }
                        else throw e
                    }
                }
                onProgress(c + 1, chunks.size)
            }
            if (cancelled) throw CancellationException("Cancelled")
            return out.sortedBy { it.startMs }
        } finally {
            cancel()
            pcmFiles.forEach { runCatching { it.delete() } }
        }
    }

    private data class ChunkWindow(val file: File, val byteOffset: Long, val byteCount: Int, val tStart: Long, val tEnd: Long)

    private suspend fun decodeClipToMono16k(uri: Uri, inMs: Long, outMs: Long, outFile: File) = withContext(Dispatchers.IO) {
        outFile.parentFile?.mkdirs()
        outFile.delete()
        val ex = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            ex.setDataSource(context, uri, null)
            var audioIndex = -1
            var format: MediaFormat? = null
            for (i in 0 until ex.trackCount) {
                val f = ex.getTrackFormat(i)
                if (f.getString(MediaFormat.KEY_MIME).orEmpty().startsWith("audio/")) { audioIndex = i; format = f; break }
            }
            if (audioIndex < 0 || format == null) throw CaptionException(CaptionFailure.NO_AUDIO)
            ex.selectTrack(audioIndex)
            ex.seekTo(inMs * 1000L, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
            val mime = format.getString(MediaFormat.KEY_MIME)!!
            val c = MediaCodec.createDecoderByType(mime)
            codec = c
            c.configure(format, null, null, 0)
            c.start()
            var sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var encoding = format.getInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
            var resampler = LinearResampler(sampleRate, 16_000)
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            val startUs = inMs * 1000L
            val endUs = outMs * 1000L
            BufferedOutputStream(FileOutputStream(outFile)).use { bos ->
                fun emit(samples: ShortArray) {
                    if (samples.isEmpty()) return
                    val bytes = ByteArray(samples.size * 2)
                    val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
                    for (s in samples) bb.putShort(s)
                    bos.write(bytes)
                }
                while (!outputDone) {
                    coroutineContext.ensureActive()
                    if (!inputDone) {
                        val idx = c.dequeueInputBuffer(10_000)
                        if (idx >= 0) {
                            val buf = c.getInputBuffer(idx) ?: ByteBuffer.allocate(0)
                            buf.clear()
                            val size = ex.readSampleData(buf, 0)
                            if (size < 0) {
                                c.queueInputBuffer(idx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                c.queueInputBuffer(idx, 0, size, ex.sampleTime.coerceAtLeast(0), 0)
                                ex.advance()
                            }
                        }
                    }
                    val idx = c.dequeueOutputBuffer(info, 10_000)
                    when {
                        idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            val of = c.outputFormat
                            sampleRate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            channels = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                            encoding = of.getInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                            resampler = LinearResampler(sampleRate, 16_000)
                        }
                        idx >= 0 -> {
                            val ptsUs = info.presentationTimeUs
                            if (info.size > 0 && ptsUs <= endUs + 50_000L && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && ptsUs < endUs) {
                                val buf = c.getOutputBuffer(idx)
                                if (buf != null) {
                                    val rawBytes = ByteArray(info.size)
                                    buf.duplicate().apply { position(info.offset); limit(info.offset + info.size) }.get(rawBytes)
                                    val pcm16 = runCatching { AudioExtractor.toPcm16(rawBytes, encoding) }.getOrNull()
                                    if (pcm16 != null && pcm16.size >= 2) {
                                        val interleaved = ShortArray(pcm16.size / 2)
                                        ByteBuffer.wrap(pcm16).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(interleaved)
                                        val mono = mixInterleavedToMono(interleaved, interleaved.size, channels)
                                        // Seek-to-sync decodes from the preceding keyframe: trim everything before the clip in-point.
                                        val usPerFrame = 1_000_000.0 / sampleRate.coerceAtLeast(1)
                                        val fromFrame = if (ptsUs < startUs) ((startUs - ptsUs) / usPerFrame).toLong().coerceIn(0L, mono.size.toLong()).toInt() else 0
                                        val toFrame = if (ptsUs + (mono.size * usPerFrame).toLong() <= endUs) mono.size
                                            else ((endUs - ptsUs) / usPerFrame).toLong().coerceIn(0L, mono.size.toLong()).toInt()
                                        if (toFrame > fromFrame) {
                                            val trimmed = if (fromFrame == 0 && toFrame == mono.size) mono else mono.copyOfRange(fromFrame, toFrame)
                                            emit(resampler.feed(trimmed, trimmed.size))
                                        }
                                    }
                                }
                            }
                            c.releaseOutputBuffer(idx, false)
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                            if (ptsUs > endUs + 200_000L) outputDone = true
                        }
                    }
                }
                emit(resampler.flush())
            }
            if (outFile.length() < 320) throw CaptionException(CaptionFailure.NO_AUDIO)
        } catch (e: CaptionException) { throw e }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { throw CaptionException(CaptionFailure.NO_AUDIO) }
        finally {
            runCatching { codec?.stop() }; runCatching { codec?.release() }; runCatching { ex.release() }
        }
    }

    @RequiresApi(31)
    private suspend fun recognizeChunk(file: File, offset: Long, count: Int, languageTag: String): String {
        val timeoutResult = withTimeoutOrNull(60_000L) {
            suspendCancellableCoroutine { cont ->
                val pipe = try { ParcelFileDescriptor.createPipe() } catch (e: Exception) {
                    cont.resumeWith(Result.failure(CaptionException(CaptionFailure.GENERIC))); return@suspendCancellableCoroutine
                }
                val readSide = pipe[0]
                val writeSide = pipe[1]
                val finished = AtomicBoolean(false)
                lateinit var recognizer: SpeechRecognizer
                fun cleanup() {
                    if (!finished.compareAndSet(false, true)) return
                    runCatching { recognizer.destroy() }
                    activeRecognizer = null
                    runCatching { readSide.close() }
                    activeReadSide = null
                    closerPfdOnly()
                }

                val writer = Thread({
                    try {
                        RandomAccessFile(file, "r").use { raf ->
                            raf.seek(offset)
                            ParcelFileDescriptor.AutoCloseOutputStream(writeSide).use { out ->
                                val buf = ByteArray(16_384)
                                var remaining = count
                                while (remaining > 0 && !cont.isCancelled) {
                                    val n = raf.read(buf, 0, minOf(buf.size, remaining))
                                    if (n <= 0) break
                                    out.write(buf, 0, n)
                                    remaining -= n
                                }
                                out.flush()
                            }
                        }
                    } catch (_: Exception) { /* broken pipe when recognizer ends early */ } finally {
                        runCatching { writeSide.close() }
                    }
                }, "cf-caption-pipe").apply { isDaemon = true; start() }

                recognizer = try {
                    SpeechRecognizer.createOnDeviceSpeechRecognizer(context.applicationContext)
                } catch (_: Exception) {
                    runCatching { readSide.close() }; runCatching { writeSide.close() }
                    cont.resumeWith(Result.failure(CaptionException(CaptionFailure.NO_SERVICE)))
                    return@suspendCancellableCoroutine
                }
                activeRecognizer = recognizer
                activeReadSide = readSide

                recognizer.setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {}
                    override fun onBeginningOfSpeech() {}
                    override fun onRmsChanged(rmsdB: Float) {}
                    override fun onBufferReceived(buffer: ByteArray?) {}
                    override fun onEndOfSpeech() {}
                    override fun onPartialResults(partialResults: Bundle?) {}
                    override fun onEvent(eventType: Int, params: Bundle?) {}

                    override fun onResults(results: Bundle?) {
                        val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                        cleanup()
                        if (cont.isActive) cont.resumeWith(Result.success(text))
                    }

                    override fun onError(error: Int) {
                        cleanup()
                        if (!cont.isActive) return
                        when (error) {
                            SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> cont.resumeWith(Result.success(""))
                            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> cont.resumeWith(Result.failure(CaptionException(CaptionFailure.MIC_PERMISSION)))
                            SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> cont.resumeWith(Result.failure(CaptionException(CaptionFailure.MODEL_UNAVAILABLE)))
                            SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> cont.resumeWith(Result.failure(CaptionException(CaptionFailure.MODEL_UNAVAILABLE)))
                            SpeechRecognizer.ERROR_RECOGNIZER_BUSY, SpeechRecognizer.ERROR_TOO_MANY_REQUESTS -> cont.resumeWith(Result.failure(CaptionException(CaptionFailure.BUSY)))
                            else -> cont.resumeWith(Result.failure(CaptionException(CaptionFailure.GENERIC)))
                        }
                    }
                })
                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
                    putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, readSide)
                    putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
                    putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                    putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, 16_000)
                    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 15_000L)
                    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 8_000L)
                }
                try {
                    recognizer.startListening(intent)
                } catch (_: Exception) {
                    cleanup()
                    if (cont.isActive) cont.resumeWith(Result.failure(CaptionException(CaptionFailure.NO_SERVICE)))
                }
                cont.invokeOnCancellation { cleanup() }
            }
        }
        if (cancelled) throw CancellationException("Cancelled")
        if (timeoutResult == null) throw CaptionException(CaptionFailure.BUSY)
        return timeoutResult
    }
}
