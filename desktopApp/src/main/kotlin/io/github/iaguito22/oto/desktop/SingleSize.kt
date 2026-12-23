package io.github.iaguito22.oto.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import io.github.iaguito22.oto.KeyValueFile

/**
 * Un tamaño de «Una ventana» que se recuerda por separado en ventana y maximizada: cambiarlo en una no toca la otra.
 * La maximizada parte del valor de la ventana mientras no tenga el suyo.
 */
internal class SingleSize(private val kv: KeyValueFile, private val key: String, default: Float, private val range: ClosedFloatingPointRange<Float>) {
    private val maximizedKey = key + "_max"
    private var window by mutableFloatStateOf(read(key) ?: default)
    private var full by mutableFloatStateOf(read(maximizedKey) ?: window)

    private fun read(name: String) = kv.getString(name)?.toFloatOrNull()?.takeIf { it.isFinite() }?.coerceIn(range)

    operator fun get(maximized: Boolean): Float = if (maximized) full else window

    /** Solo en memoria: al arrastrar un borde se guarda al soltar, con [save]. */
    operator fun set(maximized: Boolean, value: Float) {
        val fitted = value.coerceIn(range)
        if (maximized) full = fitted else window = fitted
    }

    fun save(maximized: Boolean) {
        // Antes del primer cambio en ventana, la maximizada fija el suyo: si no, al reabrir heredaría el nuevo.
        if (!maximized && kv.getString(maximizedKey) == null) kv.putString(maximizedKey, full.toString())
        kv.putString(if (maximized) maximizedKey else key, get(maximized).toString())
    }
}
