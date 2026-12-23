package com.clipforge.feature.editor

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import com.clipforge.core.data.VoiceNoiseDsp
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Media3 PCM wrapper around VoiceNoiseDsp; processes mixed audio on export. */
@UnstableApi
class VoiceDenoiseProcessor : BaseAudioProcessor() {
    private var dsp: VoiceNoiseDsp? = null

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        dsp = VoiceNoiseDsp(inputAudioFormat.sampleRate, inputAudioFormat.channelCount)
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val bytes = inputBuffer.remaining()
        val pcm = ShortArray(bytes / 2)
        val view = inputBuffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        for (i in pcm.indices) pcm[i] = view.short
        dsp?.processInPlace(pcm)
        val out = replaceOutputBuffer(bytes).order(ByteOrder.LITTLE_ENDIAN)
        for (s in pcm) out.putShort(s)
        out.flip()
        // Consume the caller's buffer; leaving its position untouched would replay the same PCM forever.
        inputBuffer.position(inputBuffer.limit())
    }

    override fun onFlush() { dsp?.reset() }
}
