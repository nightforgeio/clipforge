package com.clipforge.feature.recorder

import android.media.MediaFormat

/** Receives encoded audio/video from the engine. Implementations must not block the encoder threads. */
interface SampleSink {
    fun onFormat(track: Int, format: MediaFormat)
    fun onSample(sample: EncodedSample)
}
