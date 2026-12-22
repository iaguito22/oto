package io.github.iaguito22.oto.desktop.playback

import io.github.iaguito22.oto.dj.AudioMetrics

/**
 * Qué canción de la cola del DJ analizar por adelantado. El PC no precarga la cola (el móvil sí): sin esto el DJ solo
 * conocía el tempo, el tono y el volumen de lo ya sonado y elegía a ciegas (noche del 23/11). Con la cola analizada, la
 * revisión por tempo ([io.github.iaguito22.oto.dj.Dj.retuneUpcomingTempo]) puede cambiar las que no cuadran, y lo
 * analizado queda para siempre en la caché, así que cada sesión elige mejor.
 */
internal object DjScout {
    /** Canciones bajadas de YouTube para analizar por cada una que suena: cada una es una petición y unos MB. */
    const val SCOUTS_PER_TRACK = 3

    /**
     * DJ Club: el selector compara hasta cuatro candidatas por hueco en dos huecos ([io.github.iaguito22.oto.dj.DjClubSelector]),
     * y las que no estén analizadas hay que bajarlas (calidad baja). En el banco `graves56` salen ~1,9 análisis por canción.
     */
    const val CLUB_SCOUTS_PER_TRACK = 6

    /** Descargas por canción que suena: más en el Club, salvo con Ahorro de datos. */
    fun budget(club: Boolean, dataSaver: Boolean): Int = when {
        dataSaver -> 0
        club -> CLUB_SCOUTS_PER_TRACK
        else -> SCOUTS_PER_TRACK
    }

    /**
     * Lo que se analiza por adelantado en el DJ Club: primero la cola (lo que va a sonar) y luego las candidatas del
     * selector que no estén ya en ella. Con Ahorro de datos, de las candidatas solo las descargadas: no se baja nada
     * que quizá no suene.
     */
    fun withShortlist(upcoming: List<String>, shortlist: List<String>, dataSaver: Boolean, local: (String) -> Boolean): List<String> {
        val queued = upcoming.toHashSet()
        return upcoming + shortlist.filter { it !in queued && (!dataSaver || local(it)) }.distinct()
    }

    /**
     * La primera de [upcoming] (en orden: la más cercana antes) sin analizar ni en [skip]. Las descargadas no cuestan
     * red y van aunque no quede presupuesto. null: nada que hacer.
     */
    fun pick(
        upcoming: List<String>,
        skip: Set<String>,
        known: (String) -> Boolean,
        local: (String) -> Boolean,
        networkBudgetLeft: Int,
    ): String? = upcoming.firstOrNull { id ->
        id !in skip && !known(id) && (networkBudgetLeft > 0 || local(id))
    }

    /**
     * Si ya está analizada con el análisis de ahora. Uno anterior ([AudioMetrics.VERSION], sin la rejilla de la IA) se
     * vuelve a analizar: la caché del PC de Iago tenía 683 análisis v5 y ninguno v8 (13/12), y con ellos el DJ mezclaba
     * Animals a 126 BPM en vez de 95. Sin análisis, basta el tempo del índice, salvo con [needsAudio] (DJ y DJ rápido):
     * el trozo del rápido y el juez del selector usan el análisis entero, y la caché con límite (c1f46c9c) lo expulsa
     * dejando el tempo en el índice. El móvil vuelve a analizar lo que no esté entero.
     */
    fun known(analysisVersion: Int?, hasTempoProfile: Boolean, needsAudio: Boolean = false): Boolean =
        if (analysisVersion != null) analysisVersion >= AudioMetrics.VERSION else hasTempoProfile && !needsAudio

    /**
     * Las rondas de análisis por adelantado de la canción que suena. Cada análisis encadena el siguiente (en todos los
     * modos, no solo en la radio o el Club): el 20/12, en DJ rápido, tras el primero no se analizaba nada más hasta otro
     * aviso, porque la revisión por tempo pedía el siguiente con este trabajo aún activo. En seis minutos se analizó una
     * sola canción; el resto de la cola llegaba sin tempo y la mezcla acababa en «tempo lejos», corte o fundido.
     *
     * Para que encadenar no sea un bucle, cada canción se intenta una vez por canción que suena (aunque falle su análisis
     * o sea un archivo descargado, que no gasta presupuesto), y las bajadas de red tienen tope ([budget]). Se usa desde
     * varios hilos (el trabajo del análisis y quien lo pide).
     */
    class Round {
        private var trackId: String? = null
        private val tried = HashSet<String>()

        /** Descargas de red usadas con la canción que suena. */
        @Volatile var networkUsed = 0
            private set

        /** Empieza otra ronda si cambió la canción que suena. */
        @Synchronized fun forTrack(currentId: String) {
            if (trackId == currentId) return
            trackId = currentId
            tried.clear()
            networkUsed = 0
        }

        /**
         * La siguiente por analizar ([pick]) sin repetir las ya intentadas en esta ronda; la apunta como intentada.
         * null: nada que hacer hasta otra canción o una cola nueva.
         */
        @Synchronized fun next(
            upcoming: List<String>,
            skip: Set<String>,
            known: (String) -> Boolean,
            local: (String) -> Boolean,
            budget: Int,
        ): String? = pick(upcoming, skip + tried, known, local, budget - networkUsed)?.also { tried += it }

        /** Se pidió de verdad a YouTube: gasta una bajada (las descargadas y lo abortado por Ahorro de datos, no). */
        @Synchronized fun downloaded() {
            networkUsed++
        }

        /**
         * Cortada antes de acabar (empieza a prepararse una mezcla, [pick] la vuelve a dar): se podrá intentar otra vez
         * en esta ronda. Un fallo de verdad no se suelta: no hay bucle sobre algo que no se puede analizar.
         */
        @Synchronized fun interrupted(id: String) {
            tried -= id
        }
    }
}
