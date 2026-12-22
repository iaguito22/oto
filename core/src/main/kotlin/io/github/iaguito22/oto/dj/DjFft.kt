package io.github.iaguito22.oto.dj

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

// Transformadas de Fourier del DJ, con las tablas ya calculadas para poder reutilizarlas.

/**
 * FFT radix-2 iterativa de Cooley-Tukey (sin asignaciones dentro de la transformada).
 */
class Radix2Fft(val size: Int) {
    init {
        require(size > 1 && (size and (size - 1)) == 0) { "FFT size must be power of 2, was $size" }
    }

    private val bitRev = IntArray(size)
    private val cosTable = DoubleArray(size / 2)
    private val sinTable = DoubleArray(size / 2)
    private val halfSize = size / 2
    private val halfBitRev = IntArray(halfSize)
    val re = DoubleArray(size)
    val im = DoubleArray(size)

    init {
        val bits = Integer.numberOfTrailingZeros(size)
        for (i in 0 until size) {
            bitRev[i] = Integer.reverse(i) ushr (32 - bits)
        }
        if (bits > 1) {
            val hBits = bits - 1
            for (i in 0 until halfSize) {
                halfBitRev[i] = Integer.reverse(i) ushr (32 - hBits)
            }
        }
        for (k in 0 until halfSize) {
            val angle = -2.0 * PI * k / size
            cosTable[k] = cos(angle)
            sinTable[k] = sin(angle)
        }
    }

    /**
     * Calcula el espectro de magnitud en `outMag[0 .. size/2]` mediante Real-FFT de tamaño `size/2`
     * (empaquetado par/impar → exactamente el mismo espectro con la mitad de operaciones FFT).
     */
    fun magnitudeSpectrum(windowedFrame: DoubleArray, outMag: DoubleArray) {
        val m = halfSize
        val bins = min(outMag.size, m + 1)
        if (m < 2) {
            val x0 = if (windowedFrame.isNotEmpty()) windowedFrame[0] else 0.0
            val x1 = if (windowedFrame.size > 1) windowedFrame[1] else 0.0
            if (bins > 0) outMag[0] = abs(x0 + x1)
            if (bins > 1) outMag[1] = abs(x0 - x1)
            return
        }
        val wLen = windowedFrame.size
        for (i in 0 until m) {
            val j = halfBitRev[i] shl 1
            re[i] = if (j < wLen) windowedFrame[j] else 0.0
            im[i] = if (j + 1 < wLen) windowedFrame[j + 1] else 0.0
        }
        // Etapa 1 (step=1, c=1, s=0) sin multiplicaciones trigonométricas.
        var i = 0
        while (i < m) {
            val r0 = re[i]; val i0 = im[i]
            val r1 = re[i + 1]; val i1 = im[i + 1]
            re[i] = r0 + r1; im[i] = i0 + i1
            re[i + 1] = r0 - r1; im[i + 1] = i0 - i1
            i += 2
        }
        var step = 2
        while (step < m) {
            val phaseStep = m / step // twiddles de tamaño m dentro de cosTable/sinTable de tamaño 2m (paso doble)
            i = 0
            while (i < m) {
                var tabIdx = 0
                for (j in 0 until step) {
                    val c = cosTable[tabIdx]
                    val s = sinTable[tabIdx]
                    val k = i + j + step
                    val tRe = re[k] * c - im[k] * s
                    val tIm = re[k] * s + im[k] * c
                    re[k] = re[i + j] - tRe
                    im[k] = im[i + j] - tIm
                    re[i + j] += tRe
                    im[i + j] += tIm
                    tabIdx += phaseStep
                }
                i += step shl 1
            }
            step = step shl 1
        }
        if (bins > 0) outMag[0] = abs(re[0] + im[0])
        if (bins > m) outMag[m] = abs(re[0] - im[0])
        val maxK = min(bins - 1, m - 1)
        for (k in 1..maxK) {
            val mk = m - k
            val zrK = re[k]; val ziK = im[k]
            val zrM = re[mk]; val ziM = im[mk]
            val er = 0.5 * (zrK + zrM)
            val ei = 0.5 * (ziK - ziM)
            val or = 0.5 * (ziK + ziM)
            val oi = 0.5 * (zrM - zrK)
            val c = cosTable[k]
            val s = sinTable[k]
            val xr = er + (or * c - oi * s)
            val xi = ei + (or * s + oi * c)
            outMag[k] = sqrt(xr * xr + xi * xi)
        }
    }

    /** Transformada discreta compleja in-place (`inverse = true` aplica IFFT normalizada por `1/size`). */
    fun transform(reBuf: DoubleArray, imBuf: DoubleArray, inverse: Boolean = false) {
        for (i in 0 until size) {
            val j = bitRev[i]
            if (i < j) {
                val tr = reBuf[i]; reBuf[i] = reBuf[j]; reBuf[j] = tr
                val ti = imBuf[i]; imBuf[i] = imBuf[j]; imBuf[j] = ti
            }
        }
        // Etapa 1 (half=1): c=1, s=0.
        var i = 0
        while (i < size) {
            val r0 = reBuf[i]; val i0 = imBuf[i]
            val r1 = reBuf[i + 1]; val i1 = imBuf[i + 1]
            reBuf[i] = r0 + r1; imBuf[i] = i0 + i1
            reBuf[i + 1] = r0 - r1; imBuf[i + 1] = i0 - i1
            i += 2
        }
        val sign = if (inverse) -1.0 else 1.0
        var curHalf = 2
        while (curHalf < size) {
            val phaseStep = halfSize / curHalf
            i = 0
            while (i < size) {
                var tabIdx = 0
                for (j in 0 until curHalf) {
                    val c = cosTable[tabIdx]
                    val s = sinTable[tabIdx] * sign
                    val k = i + j + curHalf
                    val tRe = reBuf[k] * c - imBuf[k] * s
                    val tIm = reBuf[k] * s + imBuf[k] * c
                    reBuf[k] = reBuf[i + j] - tRe
                    imBuf[k] = imBuf[i + j] - tIm
                    reBuf[i + j] += tRe
                    imBuf[i + j] += tIm
                    tabIdx += phaseStep
                }
                i += curHalf shl 1
            }
            curHalf = curHalf shl 1
        }
        if (inverse) {
            val invN = 1.0 / size
            for (k in 0 until size) {
                reBuf[k] *= invN
                imBuf[k] *= invN
            }
        }
    }
}

/**
 * FFT mixta radix-3 + radix-2 (soporta potencias de 2 y tamaños `3 * 2^k` como 6144 para MDX-Net).
 */
class MixedRadixFft(val size: Int) {
    private val isPow2 = size > 1 && (size and (size - 1)) == 0
    private val m = if (isPow2) 0 else size / 3
    private val pow2Fft = if (isPow2) Radix2Fft(size) else null
    private val subFft = if (!isPow2) {
        require(size > 3 && size % 3 == 0 && (m and (m - 1)) == 0) {
            "MixedRadixFft size must be 2^k or 3 * 2^k, was $size"
        }
        Radix2Fft(m)
    } else null

    private val tw1Cos = DoubleArray(m) { j -> cos(2.0 * PI * j / size) }
    private val tw1Sin = DoubleArray(m) { j -> sin(2.0 * PI * j / size) }
    private val tw2Cos = DoubleArray(m) { j -> cos(4.0 * PI * j / size) }
    private val tw2Sin = DoubleArray(m) { j -> sin(4.0 * PI * j / size) }

    private val re0 = DoubleArray(m)
    private val im0 = DoubleArray(m)
    private val re1 = DoubleArray(m)
    private val im1 = DoubleArray(m)
    private val re2 = DoubleArray(m)
    private val im2 = DoubleArray(m)

    fun transform(reBuf: DoubleArray, imBuf: DoubleArray, inverse: Boolean = false) {
        pow2Fft?.let {
            it.transform(reBuf, imBuf, inverse)
            return
        }
        val sub = subFft!!
        for (p in 0 until m) {
            val idx = p * 3
            re0[p] = reBuf[idx]; im0[p] = imBuf[idx]
            re1[p] = reBuf[idx + 1]; im1[p] = imBuf[idx + 1]
            re2[p] = reBuf[idx + 2]; im2[p] = imBuf[idx + 2]
        }
        sub.transform(re0, im0, inverse)
        sub.transform(re1, im1, inverse)
        sub.transform(re2, im2, inverse)

        val sinSign = if (inverse) 1.0 else -1.0
        val s3 = sinSign * sqrt(3.0) * 0.5
        val scale = if (inverse) 1.0 / 3.0 else 1.0
        val m2 = m * 2
        for (j in 0 until m) {
            val c1 = tw1Cos[j]; val si1 = tw1Sin[j] * sinSign
            val c2 = tw2Cos[j]; val si2 = tw2Sin[j] * sinSign
            val a0Re = re0[j]; val a0Im = im0[j]
            val t1Re = re1[j] * c1 - im1[j] * si1
            val t1Im = re1[j] * si1 + im1[j] * c1
            val t2Re = re2[j] * c2 - im2[j] * si2
            val t2Im = re2[j] * si2 + im2[j] * c2
            val sum12Re = t1Re + t2Re
            val sum12Im = t1Im + t2Im
            val diff12Re = t1Re - t2Re
            val diff12Im = t1Im - t2Im
            reBuf[j] = (a0Re + sum12Re) * scale
            imBuf[j] = (a0Im + sum12Im) * scale
            reBuf[m + j] = (a0Re - 0.5 * sum12Re - s3 * diff12Im) * scale
            imBuf[m + j] = (a0Im - 0.5 * sum12Im + s3 * diff12Re) * scale
            reBuf[m2 + j] = (a0Re - 0.5 * sum12Re + s3 * diff12Im) * scale
            imBuf[m2 + j] = (a0Im - 0.5 * sum12Im - s3 * diff12Re) * scale
        }
    }
}
