package com.frogstudio.core

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

object FrogMath {
    const val TWO_PI = 2.0 * PI
    const val C_NM_PER_FS = 299.792458

    fun fft(re: DoubleArray, im: DoubleArray, inverse: Boolean = false) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val tr = re[i]; re[i] = re[j]; re[j] = tr
                val ti = im[i]; im[i] = im[j]; im[j] = ti
            }
        }
        var len = 2
        while (len <= n) {
            val angle = (if (inverse) 1.0 else -1.0) * TWO_PI / len
            val wr0 = cos(angle)
            val wi0 = sin(angle)
            var i = 0
            while (i < n) {
                var wr = 1.0
                var wi = 0.0
                for (k in 0 until len / 2) {
                    val u = i + k
                    val v = u + len / 2
                    val vr = re[v] * wr - im[v] * wi
                    val vi = re[v] * wi + im[v] * wr
                    re[v] = re[u] - vr
                    im[v] = im[u] - vi
                    re[u] += vr
                    im[u] += vi
                    val nw = wr * wr0 - wi * wi0
                    wi = wr * wi0 + wi * wr0
                    wr = nw
                }
                i += len
            }
            len = len shl 1
        }
        if (inverse) {
            for (i in 0 until n) {
                re[i] /= n
                im[i] /= n
            }
        }
    }

    fun signal(a: Complex, b: Complex, mode: FrogGeometry): Complex {
        return when (mode) {
            FrogGeometry.PG, FrogGeometry.TPA -> {
                val w = b.abs2()
                Complex(a.re * w, a.im * w)
            }
            FrogGeometry.SD -> (a * a) * b.conj()
            FrogGeometry.SHG, FrogGeometry.XFROG -> a * b
        }
    }

    fun normalize(m: Array<DoubleArray>): Array<DoubleArray> {
        var mx = 0.0
        for (row in m) {
            for (v in row) {
                if (v.isFinite() && v > mx) mx = v
            }
        }
        if (mx < 1e-250) mx = 1.0
        return Array(m.size) { r -> DoubleArray(m[r].size) { c -> max(0.0, m[r][c] / mx) } }
    }

    private fun gaussianGate(n: Int, dt: Double, gateWidthFs: Double): Array<Complex> {
        val sigma = gateWidthFs.coerceIn(5.0, 150.0) / (2.0 * sqrt(ln(2.0)))
        return Array(n) { i ->
            val tau = (i - n / 2.0) * dt
            Complex(exp(-tau * tau / (2.0 * sigma * sigma)), 0.0)
        }
    }

    fun frogTrace(
        field: Array<Complex>,
        dt: Double,
        mode: FrogGeometry,
        nativeGrid: NativeGrid? = null,
        gateWidthFs: Double = 40.0
    ): Array<DoubleArray> {
        val n = field.size
        val gate = if (mode == FrogGeometry.XFROG) gaussianGate(n, dt, gateWidthFs) else field

        val nd = nativeGrid?.nd ?: n
        val nf = nativeGrid?.nf ?: n
        val dw = TWO_PI / (n * dt)
        val nativeDw = nativeGrid?.deltaOmega ?: dw
        val out = Array(nd) { DoubleArray(nf) }

        val sr = DoubleArray(n)
        val si = DoubleArray(n)

        for (d in 0 until nd) {
            val delay = if (nativeGrid != null) (d - (nd - 1) / 2.0) * nativeGrid.deltaTau / dt else (d - n / 2.0)
            for (t in 0 until n) {
                val pos = t - delay
                val j = floor(pos).toInt()
                val f = pos - j
                val g0 = if (j in 0 until n) gate[j] else Complex(0.0, 0.0)
                val g1 = if (j + 1 in 0 until n) gate[j + 1] else Complex(0.0, 0.0)
                val g = Complex(g0.re * (1.0 - f) + g1.re * f, g0.im * (1.0 - f) + g1.im * f)
                val z = signal(field[t], g, mode)
                sr[t] = z.re
                si[t] = z.im
            }
            fft(sr, si, false)
            for (k in 0 until nf) {
                val q = if (nativeGrid != null) (k - (nf - 1) / 2.0) * nativeDw / dw + n / 2.0 else k.toDouble()
                if (q < 0.0 || q > n - 1.0) {
                    out[d][k] = 0.0
                    continue
                }
                val lo = floor(q).toInt()
                val hi = min(n - 1, lo + 1)
                val f = q - lo
                val a = (lo + n / 2) % n
                val b = (hi + n / 2) % n
                val va = sr[a] * sr[a] + si[a] * si[a]
                val vb = sr[b] * sr[b] + si[b] * si[b]
                out[d][k] = va * (1.0 - f) + vb * f
            }
        }
        return out
    }

    fun traceError(measured: Array<DoubleArray>, reconstructed: Array<DoubleArray>): Double {
        var dot = 0.0; var bb = 0.0; var aa = 0.0
        for (d in measured.indices) {
            for (k in measured[d].indices) {
                val a = measured[d][k]
                val b = reconstructed[d][k]
                dot += a * b
                bb += b * b
                aa += a * a
            }
        }
        val scale = dot / max(bb, 1e-250)
        var sum = 0.0
        for (d in measured.indices) {
            for (k in measured[d].indices) {
                val q = measured[d][k] - scale * reconstructed[d][k]
                sum += q * q
            }
        }
        val res = sqrt(sum / max(aa, 1e-250))
        return if (res.isFinite()) res else 1e4
    }

    fun materialDispersion(material: String, thicknessMm: Double, wavelengthNm: Double): MaterialDispersion {
        if (material == "none" || thicknessMm == 0.0) return MaterialDispersion()
        val (b, c, range) = when (material) {
            "bk7" -> Triple(doubleArrayOf(1.03961212, .231792344, 1.01046945), doubleArrayOf(.00600069867, .0200179144, 103.560653), .3..2.5)
            "sf10" -> Triple(doubleArrayOf(1.61625977, .259229334, 1.07762317), doubleArrayOf(.0127534559, .0581983954, 116.60768), .38..2.5)
            "sf11" -> Triple(doubleArrayOf(1.73759695, .313747346, 1.89878101), doubleArrayOf(.013188707, .0623068142, 155.23629), .37..2.5)
            "silica" -> Triple(doubleArrayOf(.6961663, .4079426, .8974794), doubleArrayOf(.0684043 * .0684043, .1162414 * .1162414, 9.896161 * 9.896161), .21..3.71)
            "sapphire" -> Triple(doubleArrayOf(1.4313493, .65054713, 5.3414021), doubleArrayOf(.0726631 * .0726631, .1193242 * .1193242, 18.028251 * 18.028251), .2..5.0)
            "caf2" -> Triple(doubleArrayOf(.5675888, .4710914, 3.8484723), doubleArrayOf(.050263605 * .050263605, .1003909 * .1003909, 34.649040 * 34.649040), .23..9.7)
            "mgf2" -> Triple(doubleArrayOf(.48755108, .39875031, 2.3120353), doubleArrayOf(.04338408 * .04338408, .09461442 * .09461442, 23.793604 * 23.793604), .2..7.04)
            "lif" -> Triple(doubleArrayOf(.92549, 6.96747), doubleArrayOf(.07376 * .07376, 32.79 * 32.79), .1..10.0)
            else -> return MaterialDispersion(warning = "Unknown optical material.")
        }
        if (!thicknessMm.isFinite() || thicknessMm !in 0.0..1000.0 || !wavelengthNm.isFinite() || wavelengthNm <= 0.0) {
            return MaterialDispersion(warning = "Enter a valid wavelength and material thickness.")
        }
        val omega0 = TWO_PI * C_NM_PER_FS / wavelengthNm
        val h = .012
        val scale = thicknessMm * 1e6 / C_NM_PER_FS
        fun beta(offset: Int): Double {
            val omega = omega0 + offset * h
            val wavelengthUm = TWO_PI * C_NM_PER_FS / omega / 1000.0
            if (wavelengthUm !in range) return Double.NaN
            val l2 = wavelengthUm * wavelengthUm
            var n2 = 1.0
            for (i in b.indices) n2 += b[i] * l2 / (l2 - c[i])
            return if (n2 > 0.0) scale * sqrt(n2) * omega else Double.NaN
        }
        val v = (-2..2).map(::beta)
        if (v.any { !it.isFinite() }) return MaterialDispersion(warning = "Wavelength or derivative samples fall outside the material Sellmeier range.")
        val (a, bm, center, d, e) = v
        return MaterialDispersion(
            gddFs2 = (d - 2.0 * center + bm) / (h * h),
            todFs3 = (e - 2.0 * d + 2.0 * bm - a) / (2.0 * h * h * h),
            fodFs4 = (e - 4.0 * d + 6.0 * center - 4.0 * bm + a) / (h * h * h * h)
        )
    }

    fun simulate(
        n: Int = 64,
        durationFs: Double = 30.0,
        gddFs2: Double = 200.0,
        todFs3: Double = 0.0,
        fodFs4: Double = 0.0,
        noisePct: Double = 0.0,
        mode: FrogGeometry = FrogGeometry.SHG,
        gateWidthFs: Double = 40.0
    ): Pair<Array<DoubleArray>, Double> {
        val sigma = durationFs / (2.0 * sqrt(ln(2.0)))
        val v = 1.0 / (2.0 * sigma * sigma)
        val timeVar = max(
            0.0,
            sigma * sigma / 2.0 + gddFs2 * gddFs2 * v + gddFs2 * fodFs4 * v * v +
                (todFs3 * todFs3 / 2.0) * v * v + (5.0 * fodFs4 * fodFs4 / 12.0) * v * v * v
        )
        val rms = sqrt(timeVar)
        val spectralFwhm = 2.0 * sqrt(ln(2.0)) / sigma
        val window = max(8.0 * TWO_PI / spectralFwhm, max(192.0, 12.0 * rms))
        val dt = window / n

        val re = DoubleArray(n) { i ->
            val t = (i - n / 2.0) * dt
            exp(-t * t / (2.0 * sigma * sigma))
        }
        val im = DoubleArray(n)
        fft(re, im, false)
        for (k in 0 until n) {
            val signed = if (k <= n / 2) k else k - n
            val w = TWO_PI * signed / (n * dt)
            val p = gddFs2 * w * w / 2.0 + todFs3 * w * w * w / 6.0 + fodFs4 * w * w * w * w / 24.0
            val c = cos(p); val s = sin(p)
            val a = re[k]; val b = im[k]
            re[k] = a * c - b * s
            im[k] = a * s + b * c
        }
        fft(re, im, true)
        val field = Array(n) { Complex(re[it], im[it]) }
        val m = normalize(frogTrace(field, dt, mode, gateWidthFs = gateWidthFs))
        if (noisePct > 0.0) {
            val noise = noisePct / 100.0
            for (row in m) {
                for (k in row.indices) {
                    val g = (Random.nextDouble() + Random.nextDouble() + Random.nextDouble() + Random.nextDouble() - 2.0) / 1.155
                    row[k] = max(0.0, row[k] + noise * g)
                }
            }
        }
        return normalize(m) to dt
    }

    fun initializeField(
        n: Int,
        flatPhase: Boolean = true,
        randomComplex: Boolean = false
    ): Array<Complex> {
        val width = max(2.0, n / 8.0)
        return Array(n) { i ->
            val envelope = exp(-0.5 * ((i - n / 2.0) / width) * ((i - n / 2.0) / width))
            val amplitude = if (randomComplex) envelope * Random.nextDouble() else envelope
            val phase = when {
                flatPhase -> 0.0
                randomComplex -> Random.nextDouble() * TWO_PI
                else -> (Random.nextDouble() - 0.5) * TWO_PI
            }
            Complex(amplitude * cos(phase), amplitude * sin(phase))
        }
    }

    fun initializeField(trace: Array<DoubleArray>, initialization: String): Array<Complex> {
        val n = trace.size
        if (n == 0 || trace.any { it.size != trace[0].size }) return emptyArray()
        val correlation = DoubleArray(n) { d -> trace[d].sumOf { value -> if (value.isFinite() && value > 0.0) value else 0.0 } }
        val total = correlation.sum().takeIf { it > 1e-250 } ?: 1.0
        val center = (n - 1) / 2.0
        val variance = correlation.indices.sumOf { i ->
            val distance = i - center
            correlation[i] * distance * distance
        } / total
        val width = sqrt(variance).coerceIn(2.0, max(2.0, n / 3.0))
        return Array(n) { i ->
            if (initialization == "noise") {
                Complex((Random.nextDouble() - .5) * .6, (Random.nextDouble() - .5) * .6)
            } else {
                val offset = (i - n / 2.0) / width
                val amplitude = exp(-.5 * offset * offset)
                val phase = if (initialization == "flat") 0.0 else (Random.nextDouble() - .5) * .3
                Complex(amplitude * cos(phase), amplitude * sin(phase))
            }
        }
    }

    /** High-Speed Principal Component Generalized Projections (PCGP) for ultra-fast FROG retrieval. */
    fun pcgpStep(
        field: Array<Complex>,
        trace: Array<DoubleArray>,
        dt: Double,
        mode: FrogGeometry,
        gateWidthFs: Double = 40.0
    ): Triple<Array<Complex>, Double, Double> {
        val n = field.size
        val gate = if (mode == FrogGeometry.XFROG) gaussianGate(n, dt, gateWidthFs) else field
        val pred = frogTrace(field, dt, mode, gateWidthFs = gateWidthFs)

        var dot = 0.0; var den = 0.0
        for (d in 0 until n) {
            for (k in 0 until n) {
                dot += trace[d][k] * pred[d][k]
                den += pred[d][k] * pred[d][k]
            }
        }
        val scale = sqrt(max(1e-18, dot / max(den, 1e-250)))

        val sr = DoubleArray(n)
        val si = DoubleArray(n)
        val sigTimeRe = Array(n) { DoubleArray(n) }
        val sigTimeIm = Array(n) { DoubleArray(n) }

        for (d in 0 until n) {
            val delay = d - n / 2.0
            for (t in 0 until n) {
                val p = t - delay
                val j = floor(p).toInt()
                val f = p - j
                val g0 = if (j in 0 until n) gate[j] else Complex(0.0, 0.0)
                val g1 = if (j + 1 in 0 until n) gate[j + 1] else Complex(0.0, 0.0)
                val g = Complex(g0.re * (1.0 - f) + g1.re * f, g0.im * (1.0 - f) + g1.im * f)
                val z = signal(field[t], g, mode)
                sr[t] = z.re
                si[t] = z.im
            }
            fft(sr, si, false)
            for (k in 0 until n) {
                val idx = (k + n / 2) % n
                val amp = sqrt(max(0.0, sr[idx] * sr[idx] + si[idx] * si[idx]))
                val targetAmp = sqrt(max(0.0, trace[d][k])) / scale
                val factor = if (amp > 1e-12) targetAmp / amp else 1.0
                sr[idx] *= factor
                si[idx] *= factor
            }
            fft(sr, si, true)
            for (t in 0 until n) {
                sigTimeRe[d][t] = sr[t]
                sigTimeIm[d][t] = si[t]
            }
        }

        val nextField = Array(n) { t ->
            var sumRe = 0.0
            var sumIm = 0.0
            var norm = 0.0
            for (d in 0 until n) {
                val delay = d - n / 2.0
                val p = t - delay
                val j = floor(p).toInt()
                val f = p - j
                val g0 = if (j in 0 until n) gate[j] else Complex(0.0, 0.0)
                val g1 = if (j + 1 in 0 until n) gate[j + 1] else Complex(0.0, 0.0)
                val g = Complex(g0.re * (1.0 - f) + g1.re * f, g0.im * (1.0 - f) + g1.im * f)
                val sRe = sigTimeRe[d][t]
                val sIm = sigTimeIm[d][t]
                sumRe += sRe * g.re + sIm * g.im
                sumIm += sIm * g.re - sRe * g.im
                norm += g.abs2()
            }
            if (norm > 1e-12) Complex(sumRe / norm, sumIm / norm) else field[t]
        }

        val centeredField = centerOfMassShift(nextField)
        val mx = centeredField.maxOf { it.abs() }
        val normField = if (mx > 1e-12) Array(n) { Complex(centeredField[it].re / mx, centeredField[it].im / mx) } else centeredField
        val newErr = traceError(trace, normalize(frogTrace(normField, dt, mode, gateWidthFs = gateWidthFs)))

        return Triple(normField, newErr, 0.06)
    }

    private fun centerOfMassShift(field: Array<Complex>): Array<Complex> {
        val n = field.size
        var total = 0.0
        var moment = 0.0
        for (i in field.indices) {
            val p = field[i].abs2()
            total += p
            moment += i * p
        }
        if (total < 1e-12) return field
        val center = moment / total
        val shift = (n / 2.0 - center).roundToInt()
        if (shift == 0) return field
        return Array(n) { i ->
            val src = i - shift
            if (src in 0 until n) field[src] else Complex(0.0, 0.0)
        }
    }

    /** Single generalized-projection step with center-of-mass drift correction. */
    fun gpStep(
        field: Array<Complex>,
        trace: Array<DoubleArray>,
        dt: Double,
        mode: FrogGeometry,
        learningRate: Double,
        nativeGrid: NativeGrid? = null,
        gateWidthFs: Double = 40.0
    ): Triple<Array<Complex>, Double, Double> {
        val n = field.size
        val nd = nativeGrid?.nd ?: n
        val nf = nativeGrid?.nf ?: n
        val dw = TWO_PI / (n * dt)
        val dwM = nativeGrid?.deltaOmega ?: dw

        val gate = if (mode == FrogGeometry.XFROG) gaussianGate(n, dt, gateWidthFs) else field
        val pred = frogTrace(field, dt, mode, nativeGrid, gateWidthFs)
        var dot = 0.0; var den = 0.0
        for (d in 0 until nd) {
            for (k in 0 until nf) {
                dot += trace[d][k] * pred[d][k]
                den += pred[d][k] * pred[d][k]
            }
        }
        val scale = sqrt(max(1e-18, dot / max(den, 1e-250)))
        val gradRe = DoubleArray(n)
        val gradIm = DoubleArray(n)

        for (d in 0 until nd) {
            val delay = if (nativeGrid != null) (d - (nd - 1) / 2.0) * nativeGrid.deltaTau / dt else (d - n / 2.0)
            val sr = DoubleArray(n)
            val si = DoubleArray(n)
            for (t in 0 until n) {
                val p = t - delay
                val j = floor(p).toInt()
                val f = p - j
                val g0 = if (j in 0 until n) gate[j] else Complex(0.0, 0.0)
                val g1 = if (j + 1 in 0 until n) gate[j + 1] else Complex(0.0, 0.0)
                val g = Complex(g0.re * (1.0 - f) + g1.re * f, g0.im * (1.0 - f) + g1.im * f)
                val z = signal(field[t], g, mode)
                sr[t] = z.re
                si[t] = z.im
            }
            fft(sr, si, false)

            val rr = DoubleArray(n)
            val ri = DoubleArray(n)
            for (k in 0 until nf) {
                val x = if (nativeGrid != null) (k - (nf - 1) / 2.0) * dwM / dw + n / 2.0 else k.toDouble()
                if (x < 0.0 || x > n - 1.0) continue
                val lo = floor(x).toInt()
                val hi = min(n - 1, lo + 1)
                val f = x - lo
                val a = (lo + n / 2) % n
                val b = (hi + n / 2) % n
                val amp = sqrt(max(0.0, (1.0 - f) * (sr[a] * sr[a] + si[a] * si[a]) + f * (sr[b] * sr[b] + si[b] * si[b])))
                val target = sqrt(max(0.0, trace[d][k])) / scale
                val factor = if (amp > 1e-12) (amp - target) / amp else 0.0
                if (!factor.isFinite()) continue
                rr[a] += (1.0 - f) * factor * sr[a]
                ri[a] += (1.0 - f) * factor * si[a]
                rr[b] += f * factor * sr[b]
                ri[b] += f * factor * si[b]
            }
            fft(rr, ri, true)

            for (t in 0 until n) {
                val p = t - delay
                val j = floor(p).toInt()
                val f = p - j
                val g0 = if (j in 0 until n) gate[j] else Complex(0.0, 0.0)
                val g1 = if (j + 1 in 0 until n) gate[j + 1] else Complex(0.0, 0.0)
                val g = Complex(g0.re * (1.0 - f) + g1.re * f, g0.im * (1.0 - f) + g1.im * f)
                val a = field[t]
                val rRe = rr[t]; val rIm = ri[t]
                when (mode) {
                    FrogGeometry.PG, FrogGeometry.TPA -> {
                        val w = g.abs2()
                        gradRe[t] += rRe * w
                        gradIm[t] += rIm * w
                        if (j in 0 until n) {
                            val v = 2.0 * (rRe * a.re + rIm * a.im) * (1.0 - f)
                            gradRe[j] += v * g.re; gradIm[j] += v * g.im
                        }
                        if (j + 1 in 0 until n) {
                            val v = 2.0 * (rRe * a.re + rIm * a.im) * f
                            gradRe[j + 1] += v * g.re; gradIm[j + 1] += v * g.im
                        }
                    }
                    FrogGeometry.SD -> {
                        val dA = Complex(2.0 * a.re, 2.0 * a.im) * g.conj()
                        val q = a * a
                        gradRe[t] += rRe * dA.re + rIm * dA.im
                        gradIm[t] += -rRe * dA.im + rIm * dA.re
                        if (j in 0 until n) {
                            gradRe[j] += (1.0 - f) * (rRe * q.re + rIm * q.im)
                            gradIm[j] += (1.0 - f) * (rRe * q.im - rIm * q.re)
                        }
                        if (j + 1 in 0 until n) {
                            gradRe[j + 1] += f * (rRe * q.re + rIm * q.im)
                            gradIm[j + 1] += f * (rRe * q.im - rIm * q.re)
                        }
                    }
                    FrogGeometry.SHG, FrogGeometry.XFROG -> {
                        gradRe[t] += rRe * g.re + rIm * g.im
                        gradIm[t] += -rRe * g.im + rIm * g.re
                        if (mode != FrogGeometry.XFROG) {
                            if (j in 0 until n) {
                                gradRe[j] += (1.0 - f) * (rRe * a.re + rIm * a.im)
                                gradIm[j] += (1.0 - f) * (-rRe * a.im + rIm * a.re)
                            }
                            if (j + 1 in 0 until n) {
                                gradRe[j + 1] += f * (rRe * a.re + rIm * a.im)
                                gradIm[j + 1] += f * (-rRe * a.im + rIm * a.re)
                            }
                        }
                    }
                }
            }
        }

        var gnorm2 = 0.0
        for (t in 0 until n) gnorm2 += gradRe[t] * gradRe[t] + gradIm[t] * gradIm[t]
        val gnorm = sqrt(gnorm2)
        val oldErr = traceError(trace, normalize(pred))
        if (!gnorm.isFinite() || gnorm < 1e-14) {
            return Triple(field, oldErr, learningRate)
        }

        var step = min(0.15, learningRate) * sqrt(n.toDouble()) / gnorm
        var bestField = field
        var bestErr = oldErr
        var accepted = false
        for (attempt in 0 until 7) {
            val cand = Array(n) { t -> Complex(field[t].re - step * gradRe[t], field[t].im - step * gradIm[t]) }
            val centeredCand = centerOfMassShift(cand)
            val mx = centeredCand.maxOf { it.abs() }
            val normCand = if (mx > 1e-12) Array(n) { Complex(centeredCand[it].re / mx, centeredCand[it].im / mx) } else centeredCand
            val e = traceError(trace, normalize(frogTrace(normCand, dt, mode, nativeGrid, gateWidthFs)))
            if (e.isFinite() && e <= oldErr + 1e-9) {
                bestField = normCand
                bestErr = e
                accepted = true
                break
            }
            step *= 0.5
        }
        val nextLr = if (accepted) min(0.15, learningRate * 1.005) else max(1e-7, learningRate * 0.6)
        return Triple(bestField, bestErr, nextLr)
    }

    fun retrievedSpectrumMetrics(
        field: Array<Complex>,
        dt: Double,
        centerWavelengthNm: Double
    ): RetrievedSpectrumMetrics {
        if (field.isEmpty() || centerWavelengthNm <= 0.0) return RetrievedSpectrumMetrics()
        val re = DoubleArray(field.size) { field[it].re }
        val im = DoubleArray(field.size) { field[it].im }
        fft(re, im)
        val omega0 = TWO_PI * C_NM_PER_FS / centerWavelengthNm
        val bins = field.indices.mapNotNull { k ->
            val signed = if (k <= field.size / 2) k else k - field.size
            val omega = omega0 + TWO_PI * signed / (field.size * dt)
            if (omega <= 0.0) null else {
                val power = (re[k] * re[k] + im[k] * im[k]) * omega * omega
                Triple(omega, TWO_PI * C_NM_PER_FS / omega, power)
            }
        }.sortedBy { it.second }
        if (bins.size < 4) return RetrievedSpectrumMetrics()
        val peakIndex = bins.indices.maxByOrNull { bins[it].third } ?: return RetrievedSpectrumMetrics()
        val peak = bins[peakIndex].third
        val half = peak / 2.0
        var left = peakIndex
        var right = peakIndex
        while (left > 0 && bins[left - 1].third >= half) left--
        while (right < bins.lastIndex && bins[right + 1].third >= half) right++
        val bandwidth = if (left == 0 || right == bins.lastIndex) null else {
            fun crossing(a: Int, b: Int): Double {
                val p0 = bins[a]
                val p1 = bins[b]
                val f = ((half - p0.third) / (p1.third - p0.third)).coerceIn(0.0, 1.0)
                return p0.second + f * (p1.second - p0.second)
            }
            crossing(right, right + 1) - crossing(left - 1, left)
        }
        val dispersion = fitSpectralDispersion(field, dt, omega0, bins)
        return RetrievedSpectrumMetrics(bandwidth, bins[peakIndex].second, dispersion)
    }

    private fun fitSpectralDispersion(
        field: Array<Complex>,
        dt: Double,
        omega0: Double,
        wavelengthSortedBins: List<Triple<Double, Double, Double>>
    ): DispersionResult {
        fun invalid(reason: String) = DispersionResult(valid = false, reason = reason)
        val re = DoubleArray(field.size) { field[it].re }
        val im = DoubleArray(field.size) { field[it].im }
        fft(re, im)
        val byFrequency = wavelengthSortedBins.sortedBy { it.first }
        val spectralPeak = byFrequency.maxOfOrNull { it.third } ?: return invalid("No positive-frequency bins.")
        val center = byFrequency.minByOrNull { kotlin.math.abs(it.first - omega0) }
            ?: return invalid("No carrier-frequency bin.")
        if (center.third < spectralPeak * .025) return invalid("Carrier bin is below 2.5% of the spectral peak.")
        val peakIndex = byFrequency.indices.maxByOrNull { byFrequency[it].third } ?: return invalid("No spectral peak.")
        val half = spectralPeak * .5
        var loPeak = peakIndex
        var hiPeak = peakIndex
        while (loPeak > 0 && byFrequency[loPeak - 1].third >= half) loPeak--
        while (hiPeak < byFrequency.lastIndex && byFrequency[hiPeak + 1].third >= half) hiPeak++
        if (loPeak == 0 || hiPeak == byFrequency.lastIndex) return invalid("Spectral FWHM is unresolved.")
        fun omegaCrossing(a: Int, b: Int): Double {
            val p0 = byFrequency[a]
            val p1 = byFrequency[b]
            val f = (half - p0.third) / (p1.third - p0.third)
            return p0.first + f * (p1.first - p0.first)
        }
        val width = omegaCrossing(hiPeak, hiPeak + 1) - omegaCrossing(loPeak - 1, loPeak)
        val fitWindow = byFrequency.filter { kotlin.math.abs(it.first - omega0) <= width }
        if (fitWindow.any { it.third < spectralPeak * .025 }) {
            return invalid("A low-signal gap occurs in the carrier-centered fit window; phase unwrapping is unreliable.")
        }
        val selected = fitWindow
        if (selected.size < 7) return invalid("Only ${selected.size} significant bins in the carrier-centered 2 × FWHM fit window; at least 7 are required.")
        val samples = ArrayList<Pair<Double, Double>>(selected.size)
        var previous: Double? = null
        var maxWrappedJump = 0.0
        for ((omega, _, _) in selected) {
            val signed = ((omega - omega0) * field.size * dt / TWO_PI).roundToInt().let { i ->
                if (i >= 0) i % field.size else (field.size + i % field.size) % field.size
            }
            var phase = atan2(im[signed], re[signed]) - omega * (-(field.size / 2.0) * dt)
            phase = atan2(sin(phase), cos(phase))
            if (previous != null) {
                val jump = atan2(sin(phase - previous), cos(phase - previous))
                maxWrappedJump = max(maxWrappedJump, kotlin.math.abs(jump))
                phase = previous + jump
            }
            previous = phase
            samples += (omega - omega0) to phase
        }
        if (maxWrappedJump > PI * .95) return invalid("Adjacent spectral-phase change approaches π; phase unwrapping is ambiguous.")
        val scale = samples.maxOf { kotlin.math.abs(it.first) }
        if (scale <= 0.0) return invalid("Zero spectral fitting bandwidth.")
        val q = ArrayList<DoubleArray>(5)
        val r = Array(5) { DoubleArray(5) }
        val target = DoubleArray(samples.size) { i ->
            sqrt(selected[i].third / spectralPeak) * samples[i].second
        }
        for (degree in 0..4) {
            val v = DoubleArray(samples.size) { i ->
                sqrt(selected[i].third / spectralPeak) * (samples[i].first / scale).pow(degree)
            }
            repeat(2) {
                for (column in 0 until degree) {
                    var projection = 0.0
                    for (i in v.indices) projection += q[column][i] * v[i]
                    r[column][degree] += projection
                    for (i in v.indices) v[i] -= projection * q[column][i]
                }
            }
            val norm = hypot(v.sumOf { it * it }, 0.0).let { sqrt(it) }
            if (norm < 1e-12) return invalid("Fourth-order spectral-phase fit is ill-conditioned.")
            r[degree][degree] = norm
            for (i in v.indices) v[i] /= norm
            q += v
        }
        val rhs = DoubleArray(5) { k -> q[k].indices.sumOf { i -> q[k][i] * target[i] } }
        val coeff = DoubleArray(5)
        for (k in 4 downTo 0) {
            var value = rhs[k]
            for (column in k + 1..4) value -= r[k][column] * coeff[column]
            coeff[k] = value / r[k][k]
        }
        var residual = 0.0
        var weightSum = 0.0
        for (i in samples.indices) {
            val x = samples[i].first / scale
            val prediction = coeff[0] + coeff[1] * x + coeff[2] * x * x + coeff[3] * x.pow(3) + coeff[4] * x.pow(4)
            val weight = selected[i].third / spectralPeak
            residual += weight * (samples[i].second - prediction).pow(2)
            weightSum += weight
        }
        val rms = sqrt(residual / weightSum)
        if (rms > .25) return invalid("Fourth-order spectral-phase fit residual ${"%.3f".format(rms)} rad exceeds 0.250 rad.")
        val gdd = 2.0 * coeff[2] / scale.pow(2)
        val tod = 6.0 * coeff[3] / scale.pow(3)
        val fod = 24.0 * coeff[4] / scale.pow(4)
        if (!gdd.isFinite() || !tod.isFinite() || !fod.isFinite()) return invalid("Non-finite dispersion fit.")
        return DispersionResult(true, gdd, tod, fod, rmsRad = rms, bins = samples.size)
    }

    fun initializeSpsa(field: Array<Complex>, trace: Array<DoubleArray>, dt: Double, mode: FrogGeometry, gateWidthFs: Double): SpsaState {
        val values = DoubleArray(field.size * 2) { i -> if (i % 2 == 0) field[i / 2].re else field[i / 2].im }
        val error = traceError(trace, normalize(frogTrace(field, dt, mode, gateWidthFs = gateWidthFs)))
        return SpsaState(values, values.copyOf(), error, error, DoubleArray(values.size), DoubleArray(values.size))
    }

    fun spsaStep(
        state: SpsaState,
        trace: Array<DoubleArray>,
        dt: Double,
        mode: FrogGeometry,
        gateWidthFs: Double
    ): Triple<Array<Complex>, Double, Double> {
        val t = ++state.iteration
        val x = state.values
        val perturb = .035 / (1.0 + t / 150.0).pow(.15)
        val delta = IntArray(x.size) { if (Random.nextBoolean()) 1 else -1 }
        val plus = DoubleArray(x.size) { x[it] + perturb * delta[it] }
        val minus = DoubleArray(x.size) { x[it] - perturb * delta[it] }
        fun field(values: DoubleArray) = Array(values.size / 2) { Complex(values[it * 2], values[it * 2 + 1]) }
        fun loss(values: DoubleArray) = runCatching {
            traceError(trace, normalize(frogTrace(field(values), dt, mode, gateWidthFs = gateWidthFs)))
        }.getOrDefault(1e4)
        val plusLoss = loss(plus)
        val minusLoss = loss(minus)
        val slope = (plusLoss - minusLoss) / (2.0 * perturb)
        val candidate = x.copyOf()
        for (i in x.indices) {
            val gradient = (slope * delta[i]).coerceIn(-5.0, 5.0)
            state.firstMoment[i] = .9 * state.firstMoment[i] + .1 * gradient
            state.secondMoment[i] = .999 * state.secondMoment[i] + .001 * gradient * gradient
            val first = state.firstMoment[i] / (1.0 - .9.pow(t.toDouble()))
            val second = state.secondMoment[i] / (1.0 - .999.pow(t.toDouble()))
            val rate = state.learningRate / (1.0 + t / 400.0).pow(.25)
            candidate[i] -= rate * first / (sqrt(second) + 1e-7)
        }
        var peak = 0.0
        for (i in candidate.indices step 2) peak = max(peak, hypot(candidate[i], candidate[i + 1]))
        if (peak > 1e-12) for (i in candidate.indices) candidate[i] /= peak
        val candidateError = loss(candidate)
        if (candidateError.isFinite() && candidateError < 1e4) {
            state.values = candidate
            state.currentError = candidateError
            if (candidateError < state.bestError) {
                state.bestError = candidateError
                state.bestValues = candidate.copyOf()
            }
        } else {
            state.learningRate = max(1e-5, state.learningRate * .5)
        }
        val bestField = Array(state.bestValues.size / 2) {
            Complex(state.bestValues[it * 2], state.bestValues[it * 2 + 1])
        }
        return Triple(bestField, state.bestError, state.currentError)
    }

    fun intensityFwhmFs(field: Array<Complex>, dt: Double): Double? =
        valuesFwhmFs(DoubleArray(field.size) { field[it].abs2() }, dt)

    fun transformLimitedIntensity(field: Array<Complex>): DoubleArray {
        val n = field.size
        val factor = 16
        val m = n * factor
        val re = DoubleArray(n) { field[it].re }
        val im = DoubleArray(n) { field[it].im }
        fft(re, im)
        val fineRe = DoubleArray(m)
        val fineIm = DoubleArray(m)
        for (k in 0 until n) {
            val signed = if (k < n / 2) k else k - n
            fineRe[(signed + m) % m] = hypot(re[k], im[k])
        }
        fft(fineRe, fineIm, inverse = true)
        val centered = DoubleArray(m) { i ->
            val k = (i - m / 2 + m) % m
            fineRe[k] * fineRe[k] + fineIm[k] * fineIm[k]
        }
        val peak = centered.maxOrNull() ?: 0.0
        return if (peak > 0.0) DoubleArray(m) { centered[it] / peak } else centered
    }

    fun transformLimitedFwhmFs(field: Array<Complex>, dt: Double): Double? =
        valuesFwhmFs(transformLimitedIntensity(field), dt / 16.0)

    fun correlationFwhmFs(trace: Array<DoubleArray>, delayStepFs: Double): Double? {
        if (trace.isEmpty()) return null
        val correlation = DoubleArray(trace.size) { d -> trace[d].sum() }
        return valuesFwhmFs(correlation, delayStepFs)
    }

    private fun valuesFwhmFs(values: DoubleArray, dt: Double): Double? {
        val peak = values.maxOrNull() ?: return null
        if (peak <= 0.0) return null
        val p = values.indexOfFirst { it == peak }
        val half = peak / 2.0
        var l = p
        var r = p
        while (l > 0 && values[l] >= half) l--
        while (r < values.size - 1 && values[r] >= half) r++
        if (l == 0 || r == values.size - 1) return null
        val left = l + (half - values[l]) / (values[l + 1] - values[l])
        val right = r - 1 + (half - values[r - 1]) / (values[r] - values[r - 1])
        return (right - left) * dt
    }

    fun temporalPhase(field: Array<Complex>): DoubleArray {
        if (field.isEmpty()) return DoubleArray(0)
        val phase = DoubleArray(field.size)
        var prev = 0.0
        for (i in field.indices) {
            var p = atan2(field[i].im, field[i].re)
            if (i > 0) {
                var diff = p - prev
                while (diff > PI) diff -= TWO_PI
                while (diff < -PI) diff += TWO_PI
                p = prev + diff
            }
            phase[i] = p
            prev = p
        }
        val maxAmp = field.maxOf { it.abs() }
        if (maxAmp > 0) {
            for (i in field.indices) {
                if (field[i].abs() < 0.05 * maxAmp) phase[i] = Double.NaN
            }
        }
        return phase
    }

    fun spectralPhase(field: Array<Complex>): DoubleArray {
        if (field.isEmpty()) return DoubleArray(0)
        val n = field.size
        val re = DoubleArray(n) { field[it].re }
        val im = DoubleArray(n) { field[it].im }
        fft(re, im)
        val phase = DoubleArray(n)
        var prev = 0.0
        for (i in 0 until n) {
            var p = atan2(im[i], re[i])
            if (i > 0) {
                var diff = p - prev
                while (diff > PI) diff -= TWO_PI
                while (diff < -PI) diff += TWO_PI
                p = prev + diff
            }
            phase[i] = p
            prev = p
        }
        val maxPower = (0 until n).maxOf { re[it] * re[it] + im[it] * im[it] }
        if (maxPower > 0) {
            for (i in 0 until n) {
                val power = re[i] * re[i] + im[i] * im[i]
                if (power < 0.03 * maxPower) phase[i] = Double.NaN
            }
        }
        return phase
    }
}
