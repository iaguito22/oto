package io.github.iaguito22.oto.playback

/**
 * Por dónde va de verdad la canción mientras suena un puente. La sesión sigue callada y a 1×, para llegar cuadrada al final;
 * el puente puede ir estirado o en bucle, y la letra y la barra tienen que seguir lo que se oye. Solo en el hilo principal.
 */
internal object BridgePosition {
    private var source: (() -> Pair<String, Long>?)? = null

    /** [value]: la canción que suena y su posición en ms. */
    fun follow(value: () -> Pair<String, Long>?) { source = value }

    fun clear() { source = null }

    /** La posición de [mediaId] según el puente; null si no suena ninguno o va por otra canción. */
    fun of(mediaId: String?): Long? = source?.invoke()?.takeIf { it.first == mediaId }?.second
}
