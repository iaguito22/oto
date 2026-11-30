package io.github.iaguito22.oto.desktop

/**
 * Puerto TCP del enlace con el móvil. Primero un rango corto y fijo (48731–48740), para que una regla de
 * cortafuegos lo cubra; uno aleatorio solo si están todos ocupados. El guardado se conserva si está en el rango
 * (el móvil lo tiene en su QR); uno aleatorio de versiones anteriores vuelve al rango (el móvil lo redescubre por UDP).
 */
internal object LinkPorts {
    const val FIRST = 48731
    const val LAST = 48740
    val range = FIRST..LAST

    fun candidates(saved: Int?): List<Int> = (listOfNotNull(saved?.takeIf { it in range }) + range).distinct()

    /** [listen] abre el puerto pedido (0 = cualquiera) o lanza si está ocupado. */
    fun bind(saved: Int?, listen: (Int) -> Int): Int {
        for (port in candidates(saved)) {
            try { return listen(port) } catch (e: Exception) { timber.log.Timber.d("Puerto %d del enlace ocupado: %s", port, e.message) }
        }
        return listen(0)
    }
}
