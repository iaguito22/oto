package io.github.iaguito22.oto.dj

import java.io.File

/**
 * Índice ligero id → tempo, fiabilidad, rejilla y bombo ([DjTempoMatch.TempoProfile]) para elegir canciones que se
 * puedan cuadrar. No depende de `AudioMetrics.VERSION`: cuando sube la versión del análisis completo, lo guardado se
 * vuelve a analizar, pero el DJ sigue sabiendo el tempo de lo que ya sonó (medido: con la v5 la caché del móvil se
 * quedó casi vacía y el DJ elegía a ciegas). Tiene su propio formato (`format`); solo sube si cambia lo que significa.
 */
class DjTempoIndex(file: File?) : DjProfileIndex<DjTempoMatch.TempoProfile>(
    file, format = 1, id = { it.trackId }, at = { it.analyzedAt }, write = { it.toJson() }, read = DjTempoMatch.TempoProfile::fromJson,
) {
    /**
     * Guarda lo que más sabe entre [p] y lo que había: tempo, rejilla y fiabilidad del mejor (entera antes que a
     * medias), y el bombo del que lo tenga medido (un análisis viejo entero no midió el bombo; uno nuevo a medias, sí).
     * Devuelve si cambió algo.
     */
    fun offer(p: DjTempoMatch.TempoProfile?): Boolean =
        p != null && update(p.trackId) { old -> merge(old, p) }

    /**
     * Tempo, rejilla y fiabilidad del perfil que más sabe ([DjTempoMatch.TempoProfile.betterThan]); el bombo, por su
     * lado, del que lo midió sobre más compases ([DjTempoMatch.TempoProfile.kickBetterThan]). Así un análisis entero
     * viejo sin bombo medido no tapa el bombo de uno nuevo, y el bombo de un principio no se queda congelado cuando
     * llega otro que oyó más canción.
     */
    private fun merge(old: DjTempoMatch.TempoProfile?, new: DjTempoMatch.TempoProfile): DjTempoMatch.TempoProfile {
        if (old == null) return new
        val tempo = if (new.betterThan(old)) new else old
        val kick = if (new.kickBetterThan(old)) new else old
        return tempo.copy(kickShare = kick.kickShare, kickBars = kick.kickBars, kickAt = kick.kickAt, kickWhole = kick.kickWhole)
    }
}
