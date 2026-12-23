package io.github.iaguito22.oto.desktop.playback

/** PCM s16le estéreo → floats normalizados, para pasar señales de prueba por el camino de reproducción real. */
private fun ByteArray.toFloats(byteCount: Int) = FloatArray(byteCount / 2) { i ->
    ((this[i * 2 + 1].toInt() shl 8) or (this[i * 2].toInt() and 255)).toShort() / 32_767f
}

/** [StereoBandFilter.processFloatToPcm16] sobre un bloque s16le, en su sitio y desde [startByte]. */
internal fun StereoBandFilter.processPcm16(buffer: ByteArray, byteCount: Int, bands: MixBands, masterGain: Float, startByte: Int = 0) =
    processFloatToPcm16(buffer.toFloats(byteCount), byteCount / 4, buffer, bands, masterGain, startFrame = startByte / 4, outByteOffset = startByte)
