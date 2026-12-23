package io.github.iaguito22.oto.desktop.playback

/** El fallo de reproducción que se enseña: el texto entero (al pasar el ratón) y las versiones que caben en el reproductor. */
internal data class PlaybackNotice(val full: String, val short: String, val tiny: String) {
    companion object {
        const val Failed = "No se pudo reproducir. Pulsa para reintentar."
        const val Offline = "Sin conexión. Oto lo sigue intentando."
        private const val NoAudio = "YouTube no da audio ahora mismo"

        fun noAudio(failures: Int) = "$NoAudio ($failures canciones seguidas). Pulsa para reintentar."

        /** [error] es lo que trae el estado; puede ser también un mensaje ajeno, largo o en inglés. */
        fun of(error: String): PlaybackNotice = when {
            error == Offline -> PlaybackNotice(error, "Sin conexión · Reintentando", "Sin red")
            error.startsWith(NoAudio) -> PlaybackNotice(error, "YouTube no da audio · Reintentar", "Reintentar")
            else -> PlaybackNotice(error, "No carga · Reintentar", "Reintentar")
        }
    }
}
