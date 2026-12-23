package io.github.iaguito22.oto.dj

/** Analiza de una vez una señal de prueba de 16 bits. */
fun AudioAnalyzer.analyzePcm16(trackId: String, samples: ShortArray, sampleRate: Int, channels: Int = 1): AudioMetrics {
    val s = AudioAnalyzer.Session(trackId, sampleRate, channels)
    s.feedSamples(FloatArray(samples.size) { samples[it] * (1f / 32768f) })
    return s.finish()
}

fun AudioAnalyzer.analyzePcm16Bytes(trackId: String, bytes: ByteArray, sampleRate: Int, channels: Int = 1): AudioMetrics {
    val s = AudioAnalyzer.Session(trackId, sampleRate, channels)
    s.feedPcm16(bytes)
    return s.finish()
}
