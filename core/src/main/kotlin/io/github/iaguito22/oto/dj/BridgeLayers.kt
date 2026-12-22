package io.github.iaguito22.oto.dj

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

// La entrada de B por capas (graves, golpes y resto) y lo que hace falta para medirlas.

/**
 * Entrada de la instrumental de B por capas (Iago, 11/12: «que la instrumental de B entre instrumento a instrumento,
 * el beat primero, en vez de fundido todo junto»; ganó 5 de 5 en la escucha a ciegas de la noche). Los graves de B
 * (bombo y bajo) entran en el cambio de graves, cuando se van los de A; sus golpes de medios y agudos,
 * [DRUMS_AFTER_BASS_BARS] compás después; el resto (acordes, melodía), [MUSIC_AFTER_BASS_BARS] compases después del
 * cambio. A suelta sus graves y sus golpes en el cambio de graves (queda un compás sin golpes agudos de ninguna; así
 * se oyó y ganó) y su música cuando entra la de B. Cada capa sube en el pulso de antes y está entera en la parte
 * fuerte. Desde el 12/12 A se va más despacio (Iago: «la instrumental de A se va muy bruscamente», «el beat de A corta
 * muy brusco»): sus golpes de arriba siguen el compás del cambio, hasta que están los de B, y su música se funde con la
 * de B durante [A_MUSIC_FADE_BARS] compases; sus graves siguen cambiando en un pulso. En el prototipo los golpes de B entraban un compás antes que sus graves: sus platos (+20–30 dB por encima
 * de 6 kHz, medido en In the End) sonaban sobre un tramo de A con casi solo graves («cuando debería sonar solo el
 * bajo suena también frecuencias muy agudas»). Las voces van aparte (`vocalHandoff`).
 */
/**
 * Si B trae su propia subida al cambio de instrumental ([endFrame]; sus agudos crecen [RISER_OWN_DB] o más en el compás
 * de antes), lo deja en la nota: ahí A suelta su instrumental de golpe (ver [layersWithDrop]). Iago, 12/12 (escucha
 * 8782, su único 5: La Favorita → Feel This Moment en Club): «hay un sweep al cambio de instrumental, creo que viene de
 * B, y queda muy bien… podríamos hacerlo artificialmente para otras canciones». Era de B. Un barrido artificial cuando
 * B no lo trae se probó a ciegas (escucha 8785, 12/12) y nunca ganó a la misma mezcla sin él (sin barrido 2, con
 * barrido 0, igual 2): se quitó.
 */
internal fun noteOwnRise(frames: Int, endFrame: Int, beat: Int, ownRiseDb: Double, notes: MutableList<String>?) {
    if (endFrame - 4 * beat < 0 || endFrame >= frames) return
    if (ownRiseDb >= RISER_OWN_DB) {
        notes?.add("B entra con su propia subida (+${"%.0f".format(ownRiseDb)} dB): A suelta su instrumental de golpe")
    }
}

/**
 * Las capas, sabiendo si B entra con su propia subida al cambio de instrumental: entonces el cambio es un drop y A
 * suelta su instrumental de golpe, como antes del 12/12 (así sonó La Favorita → Feel This Moment en Club, el único 5
 * de la escucha 8782, y Iago no quiere que cambie). [highB]: los agudos de B (o su instrumental) en el tiempo del
 * cruce; [changeOf]: dónde cambia la instrumental con esas capas. Devuelve las capas y la subida medida (dB).
 */
internal fun layersWithDrop(sr: Int, beatMs: Double, swapFrame: Int, frames: Int, highB: FloatArray, changeOf: (Layers) -> Int): Pair<Layers, Double> {
    val plain = Layers(sr, beatMs, swapFrame, frames)
    val change = changeOf(plain)
    val rise = hfRiseDb(highB, change - 4 * plain.beat, change)
    return (if (rise >= RISER_OWN_DB) Layers(sr, beatMs, swapFrame, frames, dropB = true) else plain) to rise
}

/** Cuánto (dB) crecen los agudos de [stereo] en `[from, to)`: el último cuarto frente a la primera mitad. */
private fun hfRiseDb(stereo: FloatArray, from: Int, to: Int): Double {
    val frames = stereo.size / 2
    if (from < 1 || to > frames || to - from < 8) return 0.0
    fun power(a: Int, b: Int): Double {
        var s = 0.0
        for (f in a until b) {
            val l = stereo[f * 2] - stereo[(f - 1) * 2]
            val r = stereo[f * 2 + 1] - stereo[(f - 1) * 2 + 1]
            s += (l * l + r * r).toDouble()
        }
        return s / max(1, b - a)
    }
    val len = to - from
    return 10.0 * log10((power(to - len / 4, to) + 1e-12) / (power(from, from + len / 2) + 1e-12))
}

/** [slam]: todo lo de B entra a la vez en el cambio de graves ([DjBridgeSpec.dropCut]) y A se va de golpe con él. */
internal class Layers(sr: Int, beatMs: Double, swapFrame: Int, private val frames: Int, dropB: Boolean = false, slam: Boolean = false) {
    val dropB = dropB || slam
    val beat = (beatMs / 1000.0 * sr).roundToInt().coerceAtLeast(1)
    private val bar = beat * 4
    val bass = ((swapFrame.toDouble() / bar).roundToInt() * bar)
        .coerceIn(min(bar, frames / 2), max(min(bar, frames / 2), frames - 2 * bar))
    val drumsIn = (bass + (if (slam) 0 else DRUMS_AFTER_BASS_BARS * bar)).coerceIn(beat, max(beat, frames - beat))
    val musicIn = (bass + (if (slam) 0 else MUSIC_AFTER_BASS_BARS * bar)).coerceAtMost(max(bass, frames - beat))
    /** Hasta dónde dura la música de A si se va cuando entra la de B ([aMusic] con `at` = [musicIn]). */
    private val aMusicGone = min(musicIn + A_MUSIC_FADE_BARS * bar, frames)
    /** El tramo en el que golpes y resto llevan ganancias distintas (en A o en B): solo ahí hay que separarlos. */
    val splitFrom = (min(bass, drumsIn) - beat).coerceAtLeast(0)
    val splitTo = (if (dropB) max(musicIn, max(bass, drumsIn)) else max(aMusicGone, max(musicIn, max(bass, drumsIn)))) + 1
    fun up(i: Int, at: Int): Float {
        if (i <= at - beat) return 0f
        if (i >= at) return 1f
        return sin(smoothStep((i - (at - beat)).toFloat() / beat) * PI.toFloat() * 0.5f)
    }
    fun down(i: Int, at: Int): Float {
        if (i <= at - beat) return 1f
        if (i >= at) return 0f
        return cos(smoothStep((i - (at - beat)).toFloat() / beat) * PI.toFloat() * 0.5f)
    }
    /**
     * Los golpes de arriba de A: siguen durante el compás del cambio de graves y se van cuando están los de B. Si B
     * entra con su propia subida ([dropB]), se van de golpe con los graves, como antes del 12/12.
     */
    fun aDrums(i: Int) = if (dropB) down(i, bass) else fadeOut(i, bass - beat, drumsIn)
    /** La música de A: empieza a irse cuando sube lo de B que la sustituye ([at]) y se funde con ello en compases. */
    fun aMusic(i: Int, at: Int) = if (dropB) down(i, at) else fadeOut(i, at - beat, min(at + A_MUSIC_FADE_BARS * bar, frames))
    /** Dónde se acaba de ir la música de A con [aMusic] (`at` igual). */
    fun aMusicGoneAt(at: Int) = if (dropB) at else min(at + A_MUSIC_FADE_BARS * bar, frames)
    private fun fadeOut(i: Int, from: Int, to: Int): Float {
        if (i <= from) return 1f
        if (i >= to) return 0f
        return cos(smoothStep((i - from).toFloat() / max(1, to - from)) * PI.toFloat() * 0.5f)
    }
}

/** Los golpes de medios + agudos en un tramo; fuera, 0 (ahí golpes y resto llevan la misma ganancia). */
internal class UpperDrums(private val fromSample: Int, private val drums: FloatArray) {
    fun at(sample: Int): Float {
        val k = sample - fromSample
        return if (k >= 0 && k < drums.size) drums[k] else 0f
    }
}

/**
 * Graves de la voz (escucha 56, 15/12). El separador deja en la voz un resto del bajo por debajo de ~74 Hz: en las ocho
 * voces de R55, unos −35 dB de la voz y en contrafase con el bajo de su instrumental (correlación −0,65 a −0,94). Si la
 * voz y su bajo llevan ganancias distintas (la voz de A sobre los graves de B), ese resto suena solo: un bajo fantasma.
 *
 * Pasa a [bass] lo que [voice] tiene por debajo de [VOICE_SUB_HZ] (filtro de fase cero, así `voice + bass` no cambia),
 * solo en los bloques de [VOICE_SUB_BLOCK_SEC] en los que ese subgrave sigue al bajo (|correlación| ≥
 * [VOICE_SUB_MIN_CORR]) y se oiría: lo que cambia al moverlo (el subgrave por `|voiceGain − bassGain|`) llega a
 * [VOICE_SUB_MASKED_DB] del subgrave que suena con él (el de [bass] por `bassGain` más el de [other] por `otherGain`) y a
 * [VOICE_SUB_FLOOR]. Entre bloques, con un fundido. Un grave propio de la voz no sigue al bajo y se queda; un resto tapado
 * por los graves que suenan, también. Sin ningún bloque así no toca nada (mismo PCM). Devuelve la parte movida (0..1).
 * Sin ganancias, la voz se oye sola (sin bajo): cuenta cualquier resto que siga al bajo.
 */
internal fun returnVoiceSubBass(
    voice: FloatArray,
    bass: FloatArray,
    sr: Int,
    voiceGain: (Int) -> Float = { 1f },
    bassGain: (Int) -> Float = { 0f },
    other: FloatArray? = null,
    otherGain: (Int) -> Float = { 0f },
): Double {
    val frames = min(voice.size, bass.size) / 2
    val block = (VOICE_SUB_BLOCK_SEC * sr).roundToInt().coerceAtLeast(64)
    val blocks = frames / block
    if (blocks < 2) return 0.0
    fun mid(x: FloatArray) = FloatArray(frames) { if (it * 2 + 1 < x.size) 0.5f * (x[it * 2] + x[it * 2 + 1]) else 0f }
    val lowV = mid(voice).also { zeroPhaseSubBass(it, sr) }
    val lowB = mid(bass).also { zeroPhaseSubBass(it, sr) }
    val lowO = other?.let { mid(it).also { o -> zeroPhaseSubBass(o, sr) } }
    val masked = 10.0.pow(VOICE_SUB_MASKED_DB / 10.0)
    val follows = BooleanArray(blocks) { k ->
        val from = k * block
        val to = if (k == blocks - 1) frames else from + block
        var vv = 0.0
        var bb = 0.0
        var vb = 0.0
        var heard = 0.0
        var bed = 0.0
        for (f in from until to) {
            val v = lowV[f].toDouble()
            val b = lowB[f].toDouble()
            vv += v * v; bb += b * b; vb += v * b
            val g = bassGain(f)
            val change = v * (voiceGain(f) - g)
            val playing = b * g + (lowO?.get(f) ?: 0f) * otherGain(f)
            heard += change * change; bed += playing * playing
        }
        val n = (to - from).toDouble()
        bb > 0.0 && abs(vb) / sqrt(vv * bb) >= VOICE_SUB_MIN_CORR &&
            heard / n >= VOICE_SUB_FLOOR * VOICE_SUB_FLOOR && heard >= masked * bed
    }
    val moved = follows.count { it }
    if (moved == 0) return 0.0
    // Cuánto se mueve en cada trama: 1 o 0 en el centro de cada bloque y un fundido de un bloque entre centros.
    fun share(f: Int): Float {
        val x = (f - block / 2).toFloat() / block
        if (x <= 0f) return if (follows[0]) 1f else 0f
        val k = x.toInt()
        if (k >= blocks - 1) return if (follows[blocks - 1]) 1f else 0f
        val a = if (follows[k]) 1f else 0f
        val b = if (follows[k + 1]) 1f else 0f
        return if (a == b) a else a + (b - a) * smoothStep(x - k)
    }
    val low = lowV
    for (ch in 0..1) {
        for (f in 0 until frames) low[f] = voice[f * 2 + ch]
        zeroPhaseSubBass(low, sr)
        for (f in 0 until frames) {
            val d = low[f] * share(f)
            voice[f * 2 + ch] -= d
            bass[f * 2 + ch] += d
        }
    }
    return moved.toDouble() / blocks
}

/** Paso bajo Butterworth de orden 4 en [VOICE_SUB_HZ], hacia delante y hacia atrás (fase cero), en el sitio. */
private fun zeroPhaseSubBass(x: FloatArray, sr: Int) {
    for (reverse in listOf(false, true)) {
        val f1 = Biquad.lowpass(VOICE_SUB_HZ, sr, 0.5411961)
        val f2 = Biquad.lowpass(VOICE_SUB_HZ, sr, 1.306563)
        for (n in x.indices) {
            val i = if (reverse) x.size - 1 - n else n
            x[i] = f2.processSample(f1.processSample(x[i].toDouble())).toFloat()
        }
    }
}

/**
 * Los golpes de medios + agudos de [bands] ([DjDsp.percussiveStereo]) en `[from, to)` (frames), con contexto a cada
 * lado para el espectrograma. Antes se separaba el cruce entero: en un mashup de 28 s, ~120 MB por canción y el banco
 * de escucha se quedó sin memoria (11/12). El tramo de capas son ~2 compases.
 */
internal fun upperDrums(bands: DjDsp.ThreeBandStereo, sr: Int, from: Int, to: Int): UpperDrums {
    val frames = bands.mid.size / 2
    val lo = (from - SPLIT_CONTEXT_FRAMES).coerceIn(0, frames)
    val hi = (to + SPLIT_CONTEXT_FRAMES).coerceIn(lo, frames)
    val a = from.coerceIn(lo, hi) - lo
    val b = to.coerceIn(lo, hi) - lo
    if (b <= a) return UpperDrums(0, FloatArray(0))
    val upper = FloatArray((hi - lo) * 2) { bands.mid[lo * 2 + it] + bands.high[lo * 2 + it] }
    val drums = DjDsp.percussiveStereo(upper, sr)
    return UpperDrums((lo + a) * 2, drums.copyOfRange(a * 2, b * 2))
}

/**
 * Los golpes de [stereo] (todas las bandas, [DjDsp.percussiveStereo]) en `[from, to)` frames, por trozos de 3 s con
 * contexto a cada lado: la memoria no crece con el tramo (unos 4 MB por segundo separado de una vez).
 */
internal fun percussiveRange(stereo: FloatArray, sr: Int, from: Int, to: Int): UpperDrums {
    val frames = stereo.size / 2
    val a = from.coerceIn(0, frames)
    val b = to.coerceIn(a, frames)
    val drums = FloatArray((b - a) * 2)
    val chunk = 3 * sr
    val ctx = 2 * SPLIT_CONTEXT_FRAMES
    var s = a
    while (s < b) {
        val e = min(b, s + chunk)
        val lo = (s - ctx).coerceAtLeast(0)
        val hi = (e + ctx).coerceAtMost(frames)
        val part = DjDsp.percussiveStereo(DjDsp.sliceStereo(stereo, lo, hi - lo), sr)
        System.arraycopy(part, (s - lo) * 2, drums, (s - a) * 2, (e - s) * 2)
        s = e
    }
    return UpperDrums(a * 2, drums)
}

/**
 * Capas ([Layers]): compases tras el cambio de graves en los que entran los golpes de B y su resto. Graves, golpes un
 * compás después y el resto otro más: ganó 3 de 5 a ciegas (12/12) a los golpes con los graves y a los golpes antes.
 */
private const val DRUMS_AFTER_BASS_BARS = 1

private const val MUSIC_AFTER_BASS_BARS = 2

/** Compases en los que la música de A se funde con la de B (antes, un pulso: «se va muy bruscamente», 12/12). */
private const val A_MUSIC_FADE_BARS = 2

/** Si los agudos de B ya crecen esto en el compás de antes del cambio, B trae su barrido ([noteOwnRise]). */
private const val RISER_OWN_DB = 8.0

/** Contexto a cada lado del tramo que se separa en golpes y resto (≥ la ventana del espectrograma). */
private const val SPLIT_CONTEXT_FRAMES = 4_096

/** Corte del subgrave que [returnVoiceSubBass] devuelve de la voz al bajo (el del prototipo de la escucha 56). */
private const val VOICE_SUB_HZ = 74.0

/** Bloque (s) en el que se mide si el subgrave de la voz sigue al bajo: unas 18 vueltas a 74 Hz. */
private const val VOICE_SUB_BLOCK_SEC = 0.25

/** |Correlación| mínima entre el subgrave de la voz y el del bajo para tratarlo como bajo (R55: 0,65–0,94 en toda la voz). */
private const val VOICE_SUB_MIN_CORR = 0.5

/** Nivel eficaz mínimo de lo que cambia en un bloque (−80 dBFS): por debajo no se oye y se deja. */
private const val VOICE_SUB_FLOOR = 1e-4

/**
 * Lo que cambia al mover el subgrave, frente a los graves que suenan con él, a partir de lo que se oiría (dB): el índice
 * de enmascaramiento de un tono en la banda crítica más baja (~−15 dB, modelo psicoacústico 1 de MPEG) con 9 dB de
 * margen. Fijado antes de medir La Favorita.
 */
private const val VOICE_SUB_MASKED_DB = -24.0
