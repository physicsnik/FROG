package com.frogstudio.core

enum class FrogGeometry(val label: String) {
    SHG("SHG-FROG"),
    PG("PG-FROG"),
    SD("SD-FROG"),
    TPA("TPA-FROG (PG retrieval)"),
    XFROG("X-FROG (Gaussian gate)")
}

data class Complex(val re: Double, val im: Double) {
    operator fun plus(o: Complex) = Complex(re + o.re, im + o.im)
    operator fun minus(o: Complex) = Complex(re - o.re, im - o.im)
    operator fun times(o: Complex) = Complex(re * o.re - im * o.im, re * o.im + im * o.re)
    fun conj() = Complex(re, -im)
    fun abs2() = re * re + im * im
    fun abs() = kotlin.math.hypot(re, im)
}

data class NativeGrid(
    val nd: Int,
    val nf: Int,
    val deltaTau: Double,
    val deltaOmega: Double
)

data class FrogTraceData(
    val matrix: Array<DoubleArray>,
    val nd: Int,
    val nf: Int,
    val deltaTau: Double,
    val deltaOmega: Double,
    val omegaCenter: Double?,
    val label: String
)

data class RetrievedSpectrumMetrics(
    val bandwidthNm: Double? = null,
    val centerWavelengthNm: Double? = null,
    val dispersion: DispersionResult? = null
)

data class SpsaState(
    var values: DoubleArray,
    var bestValues: DoubleArray,
    var bestError: Double,
    var currentError: Double,
    val firstMoment: DoubleArray,
    val secondMoment: DoubleArray,
    var iteration: Int = 0,
    var learningRate: Double = 0.018
)

data class MaterialDispersion(
    val gddFs2: Double = 0.0,
    val todFs3: Double = 0.0,
    val fodFs4: Double = 0.0,
    val warning: String = ""
)

data class DispersionResult(
    val valid: Boolean,
    val gddFs2: Double = 0.0,
    val todFs3: Double = 0.0,
    val fodFs4: Double = 0.0,
    val rmsRad: Double = 0.0,
    val bins: Int = 0,
    val reason: String = ""
)

data class ScanSettings(
    val geometry: FrogGeometry = FrogGeometry.SHG,
    val integrationMs: Double = 20.0,
    val averages: Int = 1,
    val halfRangeUm: Double = 30.0,
    val stepUm: Double = 0.5,
    val subtractBackground: Boolean = false
)

data class HardwareScanPoint(
    val positionNm: Long,
    val positionMm: Double,
    val targetNm: Long,
    val errorNm: Long,
    val retries: Int,
    val wavelengthsNm: DoubleArray,
    val rawCounts: DoubleArray,
    val displayCounts: DoubleArray,
    val peakDetectorCounts: Int,
    val nearSaturation: Boolean
)
