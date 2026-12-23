package com.frogstudio.ui

import android.app.Application
import android.content.Intent
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.frogstudio.core.Complex
import com.frogstudio.core.FrogGeometry
import com.frogstudio.core.FrogMath
import com.frogstudio.core.MaterialDispersion
import com.frogstudio.core.RetrievedSpectrumMetrics
import com.frogstudio.hardware.SmarActMcsClient
import com.frogstudio.hardware.SpectrumFrame
import com.frogstudio.hardware.Usb2000PlusDriver
import com.frogstudio.service.FrogScanService
import com.hoho.android.usbserial.driver.UsbSerialDriver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.Locale

data class FrogUiState(
    val selectedTab: Int = 0,
    val geometry: FrogGeometry = FrogGeometry.SHG,
    val selectedColorMap: String = "jet",
    val specConnected: Boolean = false,
    val stageConnected: Boolean = false,
    val stagePositionNm: Long? = null,
    val statusMessage: String = "Ready. Connect hardware or simulate a trace.",
    val latestSpectrum: SpectrumFrame? = null,
    val integrationInput: String = "20",
    val averagesInput: String = "1",
    val scanRangeInput: String = "30",
    val scanStepInput: String = "0.5",
    val targetPositionInput: String = "0",
    val wavelengthMinInput: String = "",
    val wavelengthMaxInput: String = "",
    val subtractBackground: Boolean = false,
    val backgroundSpectrum: SpectrumFrame? = null,
    val liveSpectrum: Boolean = false,
    val stageMoving: Boolean = false,
    val isHardwareScanning: Boolean = false,
    val scanPointCount: Int = 0,
    val scanCenterNm: Long? = null,
    val hardwareTrace: List<com.frogstudio.core.HardwareScanPoint> = emptyList(),
    val selectedHardwarePoint: Int = -1,
    val simGridSize: Int = 128,
    val simDurationInput: String = "30",
    val simWavelengthInput: String = "800",
    val simGateWidthInput: String = "40",
    val simNoiseInput: String = "0",
    val simMaterial: String = "none",
    val simThicknessInput: String = "0",
    val simDurationFs: Double = 30.0,
    val simWavelengthNm: Double = 800.0,
    val simThicknessMm: Double = 0.0,
    val simGateWidthFs: Double = 40.0,
    val simNoisePct: Double = 0.0,
    val simMaterialDispersion: MaterialDispersion = MaterialDispersion(),
    val simSamplingInfo: String = "Grid and sampling diagnostics appear after generation.",
    val simGddFs2: Double = 200.0,
    val simTodFs3: Double = 0.0,
    val simFodFs4: Double = 0.0,
    val simGddInput: String = "200",
    val simTodInput: String = "0",
    val simFodInput: String = "0",
    val simTrace: Array<DoubleArray>? = null,
    val inputTrace: Array<DoubleArray>? = null,
    val reconstructedTrace: Array<DoubleArray>? = null,
    val retrievedField: Array<Complex>? = null,
    val retrievedFwhmFs: Double? = null,
    val retrievedFtlFwhmFs: Double? = null,
    val correlationFwhmFs: Double? = null,
    val retrievedSpectrumMetrics: RetrievedSpectrumMetrics = RetrievedSpectrumMetrics(),
    val retrievalAlgorithm: String = "pcgp",
    val retrievalRunMode: String = "auto",
    val retrievalInitial: String = "flat",
    val retrievalThresholdInput: String = "0.0001",
    val retrievalPlateauInput: String = "0",
    val retrievalMaxIterationsInput: String = "500",
    val dtFs: Double = 3.0,
    val iteration: Int = 0,
    val traceError: Double? = null,
    val isRetrieving: Boolean = false,
    val errorHistory: List<Double> = emptyList()
)

class FrogViewModel(app: Application) : AndroidViewModel(app) {
    private val usbManager = app.getSystemService(UsbManager::class.java)
    val spectrometer = Usb2000PlusDriver(usbManager)
    val stage = SmarActMcsClient(usbManager)

    private val _state = MutableStateFlow(FrogUiState())
    val state: StateFlow<FrogUiState> = _state.asStateFlow()

    private var retrievalJob: Job? = null
    private var scanJob: Job? = null
    private var liveJob: Job? = null
    @Volatile private var stopScanRequested = false

    fun setColorMap(colorMap: String) {
        _state.value = _state.value.copy(selectedColorMap = colorMap)
    }

    fun updateHardwareInputs(
        integration: String = _state.value.integrationInput,
        averages: String = _state.value.averagesInput,
        range: String = _state.value.scanRangeInput,
        step: String = _state.value.scanStepInput,
        target: String = _state.value.targetPositionInput,
        wavelengthMin: String = _state.value.wavelengthMinInput,
        wavelengthMax: String = _state.value.wavelengthMaxInput,
        subtract: Boolean = _state.value.subtractBackground
    ) {
        _state.value = _state.value.copy(
            integrationInput = integration,
            averagesInput = averages,
            scanRangeInput = range,
            scanStepInput = step,
            targetPositionInput = target,
            wavelengthMinInput = wavelengthMin,
            wavelengthMaxInput = wavelengthMax,
            subtractBackground = subtract
        )
    }

    fun setTab(index: Int) { _state.value = _state.value.copy(selectedTab = index) }
    fun setGeometry(geo: FrogGeometry) { _state.value = _state.value.copy(geometry = geo) }

    fun updateSimulationInputs(
        grid: Int = _state.value.simGridSize,
        duration: String = _state.value.simDurationInput,
        wavelength: String = _state.value.simWavelengthInput,
        gdd: String = _state.value.simGddInput,
        tod: String = _state.value.simTodInput,
        fod: String = _state.value.simFodInput,
        material: String = _state.value.simMaterial,
        thickness: String = _state.value.simThicknessInput,
        gateWidth: String = _state.value.simGateWidthInput,
        noise: String = _state.value.simNoiseInput
    ) {
        val current = _state.value
        _state.value = current.copy(
            simGridSize = grid,
            simDurationInput = duration,
            simWavelengthInput = wavelength,
            simGddInput = gdd,
            simTodInput = tod,
            simFodInput = fod,
            simMaterial = material,
            simThicknessInput = thickness,
            simGateWidthInput = gateWidth,
            simNoiseInput = noise,
            simDurationFs = duration.toDoubleOrNull()?.takeIf(Double::isFinite) ?: current.simDurationFs,
            simWavelengthNm = wavelength.toDoubleOrNull()?.takeIf(Double::isFinite) ?: current.simWavelengthNm,
            simGateWidthFs = gateWidth.toDoubleOrNull()?.takeIf(Double::isFinite) ?: current.simGateWidthFs,
            simNoisePct = noise.toDoubleOrNull()?.takeIf(Double::isFinite) ?: current.simNoisePct,
            simThicknessMm = thickness.toDoubleOrNull()?.takeIf(Double::isFinite) ?: current.simThicknessMm,
            simGddFs2 = gdd.toDoubleOrNull()?.takeIf(Double::isFinite) ?: current.simGddFs2,
            simTodFs3 = tod.toDoubleOrNull()?.takeIf(Double::isFinite) ?: current.simTodFs3,
            simFodFs4 = fod.toDoubleOrNull()?.takeIf(Double::isFinite) ?: current.simFodFs4
        )
    }

    fun applyPreset(preset: String) {
        when (preset) {
            "clean" -> updateSimulationInputs(duration = "30", gdd = "0", tod = "0", fod = "0", material = "none", thickness = "0", noise = "0")
            "chirped" -> updateSimulationInputs(duration = "25", gdd = "300", tod = "50", fod = "0", material = "none", thickness = "0", noise = "0.5")
            "glass" -> updateSimulationInputs(duration = "20", gdd = "0", tod = "0", fod = "0", material = "bk7", thickness = "10", noise = "0")
        }
    }

    fun setRetrievalAlgorithm(algorithm: String) {
        _state.value = _state.value.copy(retrievalAlgorithm = algorithm)
    }

    fun setRetrievalRunMode(mode: String) {
        _state.value = _state.value.copy(retrievalRunMode = mode)
    }

    fun setRetrievalSettings(initial: String, threshold: String, plateau: String, maxIterations: String) {
        _state.value = _state.value.copy(
            retrievalInitial = initial,
            retrievalThresholdInput = threshold,
            retrievalPlateauInput = plateau,
            retrievalMaxIterationsInput = maxIterations
        )
    }

    fun connectSpectrometer(device: UsbDevice) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val cal = spectrometer.connectAndCalibrate(device)
                _state.value = _state.value.copy(
                    specConnected = true,
                    statusMessage = "USB2000+ connected (SN: ${cal.serial})"
                )
            } catch (e: Exception) {
                _state.value = _state.value.copy(
                    specConnected = false,
                    statusMessage = "Spectrometer error: ${e.message}"
                )
            }
        }
    }

    private fun hardwareConfig(): Pair<Double, Int>? {
        val s = _state.value
        val ms = s.integrationInput.toDoubleOrNull()?.takeIf { it.isFinite() && it in 1.0..60000.0 }
        val avg = s.averagesInput.toIntOrNull()?.takeIf { it in 1..100 }
        if (ms == null || avg == null) {
            _state.value = s.copy(statusMessage = "Integration 1–60000 ms; averages 1–100.")
            return null
        }
        return ms to avg
    }

    fun acquireTestSpectrum() {
        val cfg = hardwareConfig() ?: return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val f = spectrometer.acquire(cfg.first, cfg.second)
                _state.value = _state.value.copy(latestSpectrum = f, statusMessage = "Spectrum acquired · peak ${f.peakDetectorCounts}")
            } catch (e: Exception) {
                _state.value = _state.value.copy(statusMessage = "Acquire failed: ${e.message}")
            }
        }
    }

    fun captureBackground() {
        val cfg = hardwareConfig() ?: return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val f = spectrometer.acquire(cfg.first, cfg.second)
                _state.value = _state.value.copy(backgroundSpectrum = f, subtractBackground = true, statusMessage = "Background captured. Block signal during capture.")
            } catch (e: Exception) {
                _state.value = _state.value.copy(statusMessage = "Background failed: ${e.message}")
            }
        }
    }

    fun toggleLiveSpectrum() {
        if (liveJob?.isActive == true) {
            liveJob?.cancel()
            liveJob = null
            _state.value = _state.value.copy(liveSpectrum = false, statusMessage = "Live spectrum stopped.")
            return
        }
        val cfg = hardwareConfig() ?: return
        liveJob = viewModelScope.launch(Dispatchers.IO) {
            _state.value = _state.value.copy(liveSpectrum = true)
            try {
                while (true) {
                    val f = spectrometer.acquire(cfg.first, cfg.second)
                    _state.value = _state.value.copy(latestSpectrum = f)
                    kotlinx.coroutines.delay(200)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = _state.value.copy(statusMessage = "Live spectrum stopped: ${e.message}")
            } finally {
                _state.value = _state.value.copy(liveSpectrum = false)
            }
        }
    }

    fun moveStageConfirmed(mm: Double) {
        if (!mm.isFinite() || kotlin.math.abs(mm) > 12.0) {
            _state.value = _state.value.copy(statusMessage = "Target must be within ±12 mm.")
            return
        }
        if (scanJob?.isActive == true) return
        viewModelScope.launch(Dispatchers.IO) {
            _state.value = _state.value.copy(stageMoving = true)
            try {
                val m = stage.moveDirectNm((mm * 1e6).toLong())
                _state.value = _state.value.copy(
                    stagePositionNm = m.positionNm,
                    stageMoving = false,
                    statusMessage = "Stage at ${String.format(Locale.US, "%.6f", m.positionNm / 1e6)} mm"
                )
            } catch (e: Exception) {
                _state.value = _state.value.copy(stageMoving = false, statusMessage = "Move failed: ${e.message}")
            }
        }
    }

    fun startHardwareScan(confirmed: Boolean) {
        if (!confirmed || scanJob?.isActive == true) return
        val s = _state.value
        val cfg = hardwareConfig() ?: return
        val center = s.stagePositionNm
        if (s.subtractBackground && (s.backgroundSpectrum?.integrationMs != cfg.first || s.backgroundSpectrum?.averages != cfg.second)) {
            _state.value = s.copy(statusMessage = "Capture a background with matching integration/averages or turn subtraction off.")
            return
        }
        val range = s.scanRangeInput.toDoubleOrNull()?.takeIf { it.isFinite() && it in 0.1..2000.0 }
        val step = s.scanStepInput.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 }
        if (!s.specConnected || !s.stageConnected || center == null || range == null || step == null) {
            _state.value = s.copy(statusMessage = "Connect both instruments and set scan range/step.")
            return
        }
        val half = range * 1000
        val stepNm = step * 1000
        val intervals = (2 * half / stepNm).toInt()
        if (intervals !in 1..199 || kotlin.math.abs(intervals * stepNm - 2 * half) > 1) {
            _state.value = s.copy(statusMessage = "Step must divide the range exactly (2–200 points).")
            return
        }
        val targets = (0..intervals).map { center + (-half + it * stepNm).toLong() }
        if (targets.any { kotlin.math.abs(it) > SmarActMcsClient.ENVELOPE_NM } ||
            targets.zipWithNext().any { kotlin.math.abs(it.second - it.first) > SmarActMcsClient.MAX_MOVE_NM } ||
            kotlin.math.abs(targets.first() - center) > SmarActMcsClient.MAX_MOVE_NM
        ) {
            _state.value = s.copy(statusMessage = "Scan exceeds stage envelope or 2 mm move limit.")
            return
        }
        liveJob?.cancel()
        stopScanRequested = false
        startScanService()

        scanJob = viewModelScope.launch(Dispatchers.IO) {
            val points = mutableListOf<com.frogstudio.core.HardwareScanPoint>()
            _state.value = _state.value.copy(
                isHardwareScanning = true,
                scanPointCount = targets.size,
                scanCenterNm = center,
                hardwareTrace = emptyList(),
                selectedHardwarePoint = -1
            )
            var completed = false
            try {
                targets.forEachIndexed { i, target ->
                    if (stopScanRequested) return@forEachIndexed
                    val m = stage.moveDirectNm(target, isStopped = { stopScanRequested })
                    _state.value = _state.value.copy(stagePositionNm = m.positionNm, statusMessage = "Acquiring ${i + 1}/${targets.size}")
                    val f = spectrometer.acquire(cfg.first, cfg.second)
                    val bg = s.backgroundSpectrum
                    val display = if (s.subtractBackground && bg != null && bg.integrationMs == f.integrationMs && bg.averages == f.averages) {
                        DoubleArray(f.counts.size) { (f.counts[it] - bg.counts[it]).coerceAtLeast(0.0) }
                    } else f.counts.copyOf()
                    points += com.frogstudio.core.HardwareScanPoint(
                        m.positionNm, m.positionNm / 1e6, target, m.positionNm - target, m.retries,
                        f.wavelengthsNm, f.counts, display, f.peakDetectorCounts, f.nearSaturation
                    )
                    _state.value = _state.value.copy(
                        hardwareTrace = points.toList(),
                        latestSpectrum = f,
                        selectedHardwarePoint = points.lastIndex
                    )
                }
                completed = !stopScanRequested && points.size == targets.size
                if (completed) _state.value = _state.value.copy(stagePositionNm = stage.moveDirectNm(0).positionNm)
                _state.value = _state.value.copy(
                    statusMessage = if (completed) "Scan complete · ${points.size} spectra; returned to 0 mm."
                    else "Scan stopped · ${points.size} spectra saved; stage left in place."
                )
            } catch (e: Exception) {
                _state.value = _state.value.copy(statusMessage = "Scan stopped: ${e.message}")
            } finally {
                _state.value = _state.value.copy(isHardwareScanning = false, stageMoving = false)
                stopScanService()
            }
        }
    }

    fun stopHardwareScan() {
        stopScanRequested = true
        _state.value = _state.value.copy(statusMessage = "Stop requested; current operation will finish.")
    }

    fun selectHardwarePoint(i: Int) {
        _state.value = _state.value.copy(selectedHardwarePoint = i.coerceIn(-1, _state.value.hardwareTrace.lastIndex))
    }

    fun connectStage(driver: UsbSerialDriver) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val pos = stage.connect(driver)
                _state.value = _state.value.copy(
                    stageConnected = true,
                    stagePositionNm = pos,
                    statusMessage = "SmarAct MCS connected (${pos / 1e6} mm)"
                )
            } catch (e: Exception) {
                _state.value = _state.value.copy(
                    stageConnected = false,
                    statusMessage = "Stage error: ${e.message}"
                )
            }
        }
    }

    fun generateSimulation() {
        val s = _state.value
        fun number(value: String) = value.toDoubleOrNull()?.takeIf(Double::isFinite)
        val duration = number(s.simDurationInput)
        val wavelength = number(s.simWavelengthInput)
        val gddInput = number(s.simGddInput)
        val todInput = number(s.simTodInput)
        val fodInput = number(s.simFodInput)
        val thickness = number(s.simThicknessInput)
        val gateWidth = number(s.simGateWidthInput)
        val noise = number(s.simNoiseInput)
        if (duration == null || duration !in 10.0..100.0 || wavelength == null || wavelength !in 100.0..10000.0 ||
            gddInput == null || todInput == null || fodInput == null || thickness == null || thickness !in 0.0..1000.0 ||
            gateWidth == null || gateWidth !in 5.0..150.0 || noise == null || noise !in 0.0..5.0
        ) {
            _state.value = s.copy(statusMessage = "Check simulation values: pulse 10–100 fs, wavelength 100–10000 nm, material thickness 0–1000 mm, gate 5–150 fs, and noise 0–5%.")
            return
        }
        val material = FrogMath.materialDispersion(s.simMaterial, thickness, wavelength)
        val gdd = gddInput + material.gddFs2
        val tod = todInput + material.todFs3
        val fod = fodInput + material.fodFs4
        val (trace, dt) = FrogMath.simulate(
            n = s.simGridSize,
            durationFs = duration,
            gddFs2 = gdd,
            todFs3 = tod,
            fodFs4 = fod,
            noisePct = noise,
            mode = s.geometry,
            gateWidthFs = gateWidth
        )
        val sigma = duration / (2.0 * kotlin.math.sqrt(kotlin.math.ln(2.0)))
        val window = dt * s.simGridSize
        val binsPerFwhm = (2.0 * kotlin.math.sqrt(kotlin.math.ln(2.0)) / sigma) * window / FrogMath.TWO_PI
        val nyquist = kotlin.math.PI / dt
        val requiredBandwidth = 3.0 / sigma
        val sampling = "${s.simGridSize} × ${s.simGridSize} · T=${"%.1f".format(window)} fs · dt=${"%.3f".format(dt)} fs · ${"%.1f".format(binsPerFwhm)} spectral bins/FWHM" +
            if (nyquist < requiredBandwidth) " · WARNING: temporal Nyquist is insufficient; increase grid size." else " · Temporal Nyquist OK."
        val materialText = material.warning.ifBlank {
            "Material GDD/TOD/FOD: ${"%.1f".format(material.gddFs2)} / ${"%.1f".format(material.todFs3)} / ${"%.1f".format(material.fodFs4)} fs²/fs³/fs⁴"
        }
        _state.value = s.copy(
            simDurationFs = duration,
            simWavelengthNm = wavelength,
            simThicknessMm = thickness,
            simGateWidthFs = gateWidth,
            simNoisePct = noise,
            simMaterialDispersion = material,
            simSamplingInfo = sampling,
            simTrace = trace,
            inputTrace = trace,
            reconstructedTrace = null,
            retrievedField = null,
            retrievedFwhmFs = null,
            retrievedFtlFwhmFs = null,
            correlationFwhmFs = null,
            retrievedSpectrumMetrics = RetrievedSpectrumMetrics(),
            dtFs = dt,
            iteration = 0,
            traceError = null,
            errorHistory = emptyList(),
            retrievalThresholdInput = "0.0001",
            retrievalPlateauInput = "0",
            statusMessage = "Simulated ${s.simGridSize}×${s.simGridSize} ${s.geometry.label} trace ready. $materialText"
        )
    }

    fun startRetrieval() {
        if (retrievalJob?.isActive == true) return
        val s = _state.value
        val trace = s.inputTrace ?: run {
            _state.value = s.copy(statusMessage = "Generate or import a trace first.")
            return
        }
        val maxIterations = s.retrievalMaxIterationsInput.toIntOrNull()?.coerceIn(1, 2000)
        val targetError = s.retrievalThresholdInput.toDoubleOrNull()?.takeIf(Double::isFinite)
        val plateauPercent = s.retrievalPlateauInput.toDoubleOrNull()?.takeIf(Double::isFinite)
        if (maxIterations == null || targetError == null || targetError !in 0.0001..1.0 ||
            plateauPercent == null || plateauPercent !in 0.0..100.0
        ) {
            _state.value = s.copy(statusMessage = "Set a valid iteration limit (1–2000), target error (0.0001–1), and improvement threshold (0–100%).")
            return
        }
        retrievalJob = viewModelScope.launch(Dispatchers.Default) {
            _state.value = _state.value.copy(isRetrieving = true, statusMessage = "Running phase retrieval…")
            val initialField = FrogMath.initializeField(trace, s.retrievalInitial)
            val spsa = if (s.retrievalAlgorithm == "spsa") {
                FrogMath.initializeSpsa(initialField, trace, s.dtFs, s.geometry, s.simGateWidthFs)
            } else null
            var field = initialField
            var learningRate = 0.06
            var previousError = Double.POSITIVE_INFINITY
            val history = mutableListOf<Double>()
            try {
                for (iteration in 1..maxIterations) {
                    kotlinx.coroutines.yield()
                    val (nextField, error, nextLearningRate) = when (s.retrievalAlgorithm) {
                        "pcgp" -> FrogMath.pcgpStep(field, trace, s.dtFs, s.geometry, gateWidthFs = s.simGateWidthFs)
                        "spsa" -> {
                            val result = FrogMath.spsaStep(spsa!!, trace, s.dtFs, s.geometry, s.simGateWidthFs)
                            Triple(result.first, result.second, learningRate)
                        }
                        else -> FrogMath.gpStep(
                            field, trace, s.dtFs, s.geometry, learningRate,
                            gateWidthFs = s.simGateWidthFs
                        )
                    }
                    field = nextField
                    learningRate = nextLearningRate
                    history.add(error)
                    if (iteration % 5 == 0 || iteration == maxIterations || error <= targetError) {
                        val reconstructed = FrogMath.normalize(
                            FrogMath.frogTrace(field, s.dtFs, s.geometry, gateWidthFs = s.simGateWidthFs)
                        )
                        _state.value = _state.value.copy(
                            reconstructedTrace = reconstructed,
                            retrievedField = field,
                            retrievedFwhmFs = FrogMath.intensityFwhmFs(field, s.dtFs),
                            retrievedFtlFwhmFs = FrogMath.transformLimitedFwhmFs(field, s.dtFs),
                            correlationFwhmFs = FrogMath.correlationFwhmFs(trace, s.dtFs),
                            retrievedSpectrumMetrics = FrogMath.retrievedSpectrumMetrics(field, s.dtFs, s.simWavelengthNm),
                            iteration = iteration,
                            traceError = error,
                            errorHistory = history.toList(),
                            statusMessage = "Iteration $iteration · normalized trace error ${"%.4f".format(error)}"
                        )
                    }
                    val improvement = if (previousError.isFinite() && previousError > 0.0) {
                        100.0 * (previousError - error).coerceAtLeast(0.0) / previousError
                    } else Double.POSITIVE_INFINITY
                    if (s.retrievalRunMode == "auto" &&
                        (error <= targetError || (iteration >= 10 && plateauPercent > 0.0 && improvement < plateauPercent))
                    ) break
                    previousError = error
                }
            } finally {
                _state.value = _state.value.copy(isRetrieving = false)
            }
        }
    }

    fun resetRetrieval() {
        retrievalJob?.cancel()
        retrievalJob = null
        _state.value = _state.value.copy(
            reconstructedTrace = null,
            retrievedField = null,
            retrievedFwhmFs = null,
            retrievedFtlFwhmFs = null,
            correlationFwhmFs = null,
            retrievedSpectrumMetrics = RetrievedSpectrumMetrics(),
            iteration = 0,
            traceError = null,
            errorHistory = emptyList(),
            isRetrieving = false,
            statusMessage = if (_state.value.inputTrace == null) "Ready. Generate a trace to begin." else "Retrieval results reset."
        )
    }

    fun stopRetrieval() {
        retrievalJob?.cancel()
        retrievalJob = null
        _state.value = _state.value.copy(isRetrieving = false, statusMessage = "Retrieval stopped.")
    }

    fun exportHardwareTraceCsv(): String {
        val trace = _state.value.hardwareTrace
        if (trace.isEmpty()) return ""
        val sb = StringBuilder()
        sb.append("Point,Position_mm,Position_nm,Peak_Counts,Saturation,Retries\n")
        trace.forEachIndexed { idx, pt ->
            sb.append("$idx,${pt.positionMm},${pt.positionNm},${pt.peakDetectorCounts},${pt.nearSaturation},${pt.retries}\n")
        }
        return sb.toString()
    }

    fun exportSimulatedTraceCsv(): String {
        val trace = _state.value.simTrace ?: return ""
        val sb = StringBuilder()
        sb.append("DelayIndex,FreqIndex,Counts\n")
        for (d in trace.indices) {
            for (k in trace[d].indices) {
                sb.append("$d,$k,${trace[d][k]}\n")
            }
        }
        return sb.toString()
    }

    fun exportRetrievalCsv(): String {
        val field = _state.value.retrievedField ?: return ""
        val dt = _state.value.dtFs
        val sb = StringBuilder()
        sb.append("Index,Time_fs,Intensity,Phase_rad,Re,Im\n")
        val n = field.size
        for (i in 0 until n) {
            val t = (i - n / 2.0) * dt
            val intensity = field[i].abs2()
            val phase = kotlin.math.atan2(field[i].im, field[i].re)
            sb.append("$i,$t,$intensity,$phase,${field[i].re},${field[i].im}\n")
        }
        return sb.toString()
    }

    fun generatePdfReportBytes(): ByteArray {
        val pdfDoc = android.graphics.pdf.PdfDocument()
        val pageInfo = android.graphics.pdf.PdfDocument.PageInfo.Builder(595, 842, 1).create()
        val page = pdfDoc.startPage(pageInfo)
        val canvas = page.canvas
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)

        paint.color = android.graphics.Color.rgb(10, 16, 32)
        canvas.drawRect(0f, 0f, 595f, 842f, paint)

        paint.color = android.graphics.Color.WHITE
        paint.textSize = 20f
        paint.isFakeBoldText = true
        canvas.drawText("FROG Studio · Measurement & Reconstruction Report", 30f, 50f, paint)

        paint.color = android.graphics.Color.rgb(159, 194, 255)
        paint.textSize = 10f
        paint.isFakeBoldText = false
        val dateStr = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(java.util.Date())
        canvas.drawText("Generated on: $dateStr", 30f, 70f, paint)

        paint.color = android.graphics.Color.rgb(30, 45, 80)
        canvas.drawRect(30f, 85f, 565f, 87f, paint)

        val s = _state.value
        paint.color = android.graphics.Color.rgb(232, 239, 255)
        paint.textSize = 13f
        paint.isFakeBoldText = true
        canvas.drawText("Reconstruction Summary Metrics", 30f, 110f, paint)

        paint.textSize = 10f
        paint.isFakeBoldText = false
        val metrics = listOf(
            "FROG Geometry: ${s.geometry.label}",
            "Grid Size: ${s.simGridSize} × ${s.simGridSize}",
            "Iteration: ${s.iteration} / ${s.retrievalMaxIterationsInput}",
            "Trace Error: ${s.traceError?.let { "%.4f".format(it) } ?: "N/A"}",
            "Pulse FWHM: ${s.retrievedFwhmFs?.let { "%.1f fs".format(it) } ?: "N/A"}",
            "FTL FWHM: ${s.retrievedFtlFwhmFs?.let { "%.1f fs".format(it) } ?: "N/A"}",
            "Correlation FWHM: ${s.correlationFwhmFs?.let { "%.1f fs".format(it) } ?: "N/A"}",
            "Spectral Bandwidth: ${s.retrievedSpectrumMetrics.bandwidthNm?.let { "%.2f nm".format(it) } ?: "N/A"}",
            "Center Wavelength: ${s.retrievedSpectrumMetrics.centerWavelengthNm?.let { "%.2f nm".format(it) } ?: "N/A"}"
        )

        metrics.forEachIndexed { i, text ->
            val x = if (i % 2 == 0) 30f else 300f
            val y = 130f + (i / 2) * 20f
            canvas.drawText(text, x, y, paint)
        }

        val dispersion = s.retrievedSpectrumMetrics.dispersion
        if (dispersion != null && dispersion.valid) {
            paint.color = android.graphics.Color.rgb(157, 247, 217)
            canvas.drawText(
                "Retrieved Dispersion: GDD = ${"%.1f".format(dispersion.gddFs2)} fs²  |  TOD = ${"%.1f".format(dispersion.todFs3)} fs³  |  FOD = ${"%.1f".format(dispersion.fodFs4)} fs⁴",
                30f, 230f, paint
            )
        }

        pdfDoc.finishPage(page)
        val out = java.io.ByteArrayOutputStream()
        pdfDoc.writeTo(out)
        pdfDoc.close()
        return out.toByteArray()
    }

    private fun startScanService() {
        runCatching {
            val intent = Intent(getApplication(), FrogScanService::class.java).apply {
                action = FrogScanService.ACTION_START
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                getApplication<Application>().startForegroundService(intent)
            } else {
                getApplication<Application>().startService(intent)
            }
        }
    }

    private fun stopScanService() {
        runCatching {
            val intent = Intent(getApplication(), FrogScanService::class.java).apply {
                action = FrogScanService.ACTION_STOP
            }
            getApplication<Application>().startService(intent)
        }
    }

    override fun onCleared() {
        retrievalJob?.cancel()
        scanJob?.cancel()
        liveJob?.cancel()
        stopScanService()
        viewModelScope.launch(Dispatchers.IO) {
            spectrometer.close()
            stage.close()
        }
        super.onCleared()
    }
}
