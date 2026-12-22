package io.github.iaguito22.oto.playback

import io.github.iaguito22.oto.dj.DjTempoMatch

internal fun androidDjTempoProtected(
    queueIds: List<String>,
    currentIndex: Int,
    upcomingIds: List<String>,
    lookahead: String? = null,
): Set<String> =
    buildSet {
        addAll(DjTempoMatch.protectedUpcomingIds(upcomingIds))
        for (i in currentIndex..currentIndex + 1) queueIds.getOrNull(i)?.let(::add)
        lookaheadPinned(queueIds, currentIndex, lookahead)?.let(::add)
    }

/**
 * La de después de la siguiente, si sus stems con la siguiente se separan ya por adelantado (ver `lookaheadStems` en
 * `PlaybackService`) y sigue en su sitio.
 */
private fun lookaheadPinned(queueIds: List<String>, currentIndex: Int, lookahead: String?): String? =
    lookahead?.takeIf { queueIds.getOrNull(currentIndex + 2) == it }

/**
 * DJ Club con el selector ([io.github.iaguito22.oto.dj.Dj.selectionShortlist]): la que suena y la siguiente, cuyo
 * puente se prepara (se baja entera). Lo de después son los huecos del selector. La primera de la cola del DJ tampoco la
 * cambia nunca el selector, aunque la siguiente del reproductor sea una manual.
 */
internal fun androidDjClubProtected(queueIds: List<String>, currentIndex: Int, lookahead: String? = null): Set<String> =
    buildSet {
        for (i in currentIndex..currentIndex + 1) queueIds.getOrNull(i)?.let(::add)
        lookaheadPinned(queueIds, currentIndex, lookahead)?.let(::add)
    }

/**
 * Candidatas del selector que se pueden bajar (el principio, para analizarlo) por canción que suena. Con Ahorro de datos
 * y datos móviles, ninguna: solo cuentan las ya analizadas o descargadas. Con datos móviles, la mitad.
 */
internal fun androidDjShortlistBudget(saver: Boolean, metered: Boolean): Int = when {
    saver && metered -> 0
    metered -> 3
    else -> 6
}

/**
 * Lista en aleatorio con todas las mezclas activadas ([io.github.iaguito22.oto.dj.ListMixOrder]): cuántas se pueden bajar
 * (el principio, para medir su tempo) por canción que suena. Con Ahorro de datos y datos móviles, ninguna.
 */
internal fun androidListScoutBudget(saver: Boolean, metered: Boolean): Int = when {
    saver && metered -> 0
    metered -> 1
    else -> 3
}

/**
 * La siguiente candidata del selector por analizar: ni en la cola (eso lo precarga [PlaybackService.prefetch]), ni ya
 * analizada, ni intentada antes con esta canción; sin presupuesto, solo si está descargada.
 */
internal fun androidDjShortlistTarget(
    shortlist: List<String>,
    queued: Set<String>,
    tried: Set<String>,
    known: (String) -> Boolean,
    local: (String) -> Boolean,
    budgetLeft: Int,
): String? = shortlist.firstOrNull { id ->
    id !in queued && id !in tried && !known(id) && (budgetLeft > 0 || local(id))
}

/**
 * Al arrancar el DJ, el principio de la primera ya está para analizarlo ([PlaybackService.analyzeSeedHead]): [needBytes]
 * seguidos desde el principio, la canción entera si es más corta, o descargada.
 */
internal fun androidDjSeedHeadReady(prefixBytes: Long, totalBytes: Long, downloaded: Boolean, needBytes: Long): Boolean =
    downloaded || prefixBytes >= needBytes || (totalBytes > 0L && prefixBytes >= totalBytes)
