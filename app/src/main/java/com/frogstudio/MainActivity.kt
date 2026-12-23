package com.frogstudio

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.frogstudio.core.FrogGeometry
import com.frogstudio.core.FrogMath
import com.frogstudio.ui.FrogUiState
import com.frogstudio.ui.FrogViewModel
import com.frogstudio.ui.HeatmapCanvas
import com.frogstudio.ui.LinePlotCanvas
import com.frogstudio.ui.ResidualHeatmapCanvas
import java.io.File
import java.io.FileOutputStream
import java.util.Locale

class MainActivity : ComponentActivity() {
    companion object {
        private const val ACTION_USB_PERMISSION = "com.frogstudio.USB_PERMISSION"
    }

    private val vm: FrogViewModel by viewModels()
    private lateinit var usbManager: UsbManager
    private var pendingTarget: String = ""

    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == ACTION_USB_PERMISSION) {
                val device: UsbDevice? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
                }
                val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                if (granted && device != null) {
                    if (pendingTarget == "spec") {
                        vm.connectSpectrometer(device)
                    } else if (pendingTarget == "stage") {
                        val driver = vm.stage.findSerialDrivers().firstOrNull { it.device == device }
                        if (driver != null) vm.connectStage(driver)
                    }
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        usbManager = getSystemService(UsbManager::class.java)
        val filter = IntentFilter(ACTION_USB_PERMISSION)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(usbReceiver, filter, RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(usbReceiver, filter)
        }

        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                FrogStudioApp(
                    vm = vm,
                    onRequestSpec = { requestUsbFor("spec") },
                    onRequestStage = { requestUsbFor("stage") }
                )
            }
        }
    }

    private fun requestUsbFor(target: String) {
        pendingTarget = target
        val device = if (target == "spec") {
            vm.spectrometer.findDevice()
        } else {
            vm.stage.findFirstDevice()
        } ?: run {
            Toast.makeText(this, "No matching USB device found. Check connection.", Toast.LENGTH_SHORT).show()
            return
        }

        if (usbManager.hasPermission(device)) {
            if (target == "spec") vm.connectSpectrometer(device)
            else {
                val driver = vm.stage.findSerialDrivers().firstOrNull { it.device == device }
                if (driver != null) vm.connectStage(driver)
            }
        } else {
            val pi = PendingIntent.getBroadcast(
                this,
                0,
                Intent(ACTION_USB_PERMISSION).setPackage(packageName),
                PendingIntent.FLAG_MUTABLE
            )
            usbManager.requestPermission(device, pi)
        }
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(usbReceiver) }
        super.onDestroy()
    }
}

@Composable
private fun FrogStudioApp(
    vm: FrogViewModel,
    onRequestSpec: () -> Unit,
    onRequestStage: () -> Unit
) {
    val state by vm.state.collectAsState()
    FrogStudioContent(
        state = state,
        vm = vm,
        onRequestSpec = onRequestSpec,
        onRequestStage = onRequestStage
    )
}

@Composable
private fun FrogStudioContent(
    state: FrogUiState,
    vm: FrogViewModel?,
    onRequestSpec: () -> Unit = {},
    onRequestStage: () -> Unit = {}
) {
    val context = LocalContext.current
    val clipboardManager = LocalClipboardManager.current
    val tabs = listOf("Hardware", "Simulated", "Retrieval", "Help")
    var pendingMove by remember { mutableStateOf<Double?>(null) }
    var confirmScan by remember { mutableStateOf(false) }

    pendingMove?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingMove = null },
            title = { Text("Confirm Stage Movement") },
            text = { Text("Move SmarAct MCS stage to ${"%.6f".format(target)} mm? Confirm stage travel path clear before proceeding.") },
            confirmButton = { TextButton(onClick = { pendingMove = null; vm?.moveStageConfirmed(target) }) { Text("Move") } },
            dismissButton = { TextButton(onClick = { pendingMove = null }) { Text("Cancel") } }
        )
    }

    if (confirmScan) {
        AlertDialog(
            onDismissRequest = { confirmScan = false },
            title = { Text("Confirm Hardware FROG Scan") },
            text = { Text("The stage will execute a multi-step scan around current position. Confirm optical path clear. Upon completion, stage returns to 0 mm.") },
            confirmButton = { TextButton(onClick = { confirmScan = false; vm?.startHardwareScan(true) }) { Text("Start Scan") } },
            dismissButton = { TextButton(onClick = { confirmScan = false }) { Text("Cancel") } }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0A1020))
            .padding(12.dp)
    ) {
        // Header Bar
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text("FROG Studio", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = Color(0xFFE8EFFF))
                Text("Ultrafast Optical Pulse Diagnostics", style = MaterialTheme.typography.labelSmall, color = Color(0xFF9FC2FF))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                StatusBadge(
                    label = if (state.specConnected) "Spec Ready" else "No Spec",
                    active = state.specConnected
                )
                StatusBadge(
                    label = if (state.stageMoving) "Moving" else if (state.stageConnected) "Stage Ready" else "No Stage",
                    active = state.stageConnected,
                    warning = state.stageMoving
                )
            }
        }

        Spacer(Modifier.height(8.dp))

        // System Status Banner
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = Color(0xFF121E36))
        ) {
            Text(
                text = state.statusMessage,
                style = MaterialTheme.typography.bodySmall,
                color = Color(0xFFB7C8E4),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
            )
        }

        Spacer(Modifier.height(8.dp))

        // Navigation Tabs
        TabRow(
            selectedTabIndex = state.selectedTab,
            containerColor = Color(0xFF0F1A30),
            contentColor = Color(0xFF9DF7D9)
        ) {
            tabs.forEachIndexed { idx, title ->
                Tab(
                    selected = state.selectedTab == idx,
                    onClick = { vm?.setTab(idx) },
                    text = { Text(title, fontWeight = if (state.selectedTab == idx) FontWeight.Bold else FontWeight.Normal) }
                )
            }
        }

        Spacer(Modifier.height(10.dp))

        // Main Tab Content
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val twoColumnControls = this.maxWidth >= 600.dp
            val compactPhone = this.maxWidth < 600.dp

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                when (state.selectedTab) {
                    0 -> HardwareTab(
                        state = state,
                        vm = vm,
                        twoColumnControls = twoColumnControls,
                        compactPhone = compactPhone,
                        onRequestSpec = onRequestSpec,
                        onRequestStage = onRequestStage,
                        onPendingMove = { target -> pendingMove = target },
                        onConfirmScan = { confirmScan = true },
                        onCopyCsv = { csv ->
                            if (csv.isNotBlank()) {
                                clipboardManager.setText(AnnotatedString(csv))
                                Toast.makeText(context, "Hardware trace CSV copied to clipboard", Toast.LENGTH_SHORT).show()
                            }
                        }
                    )
                    1 -> SimulationTab(
                        state = state,
                        vm = vm,
                        twoColumnControls = twoColumnControls,
                        compactPhone = compactPhone,
                        onCopyCsv = { csv ->
                            if (csv.isNotBlank()) {
                                clipboardManager.setText(AnnotatedString(csv))
                                Toast.makeText(context, "Simulated trace copied to clipboard", Toast.LENGTH_SHORT).show()
                            }
                        }
                    )
                    2 -> RetrievalTab(
                        state = state,
                        vm = vm,
                        twoColumnControls = twoColumnControls,
                        compactPhone = compactPhone,
                        onCopyCsv = { csv ->
                            if (csv.isNotBlank()) {
                                clipboardManager.setText(AnnotatedString(csv))
                                Toast.makeText(context, "Retrieval pulse data CSV copied to clipboard", Toast.LENGTH_SHORT).show()
                            }
                        },
                        onExportPdf = {
                            val pdfBytes = vm?.generatePdfReportBytes()
                            if (pdfBytes != null) {
                                try {
                                    val file = File(context.cacheDir, "FROG_Report.pdf")
                                    FileOutputStream(file).use { it.write(pdfBytes) }
                                    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                        type = "application/pdf"
                                        putExtra(Intent.EXTRA_STREAM, uri)
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }
                                    context.startActivity(Intent.createChooser(shareIntent, "Share FROG Lab Report"))
                                } catch (e: Exception) {
                                    Toast.makeText(context, "Report export: ${e.message}", Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                    )
                    else -> HelpTab()
                }
            }
        }
    }
}

@Composable
private fun StatusBadge(label: String, active: Boolean, warning: Boolean = false) {
    val bgColor = when {
        warning -> Color(0xFF7A5400)
        active -> Color(0xFF0F5234)
        else -> Color(0xFF2A364F)
    }
    val textColor = when {
        warning -> Color(0xFFFFD580)
        active -> Color(0xFF8FF0BE)
        else -> Color(0xFF9FC2FF)
    }
    Surface(
        color = bgColor,
        shape = MaterialTheme.shapes.extraSmall,
        modifier = Modifier.padding(vertical = 2.dp)
    ) {
        Text(
            text = label,
            color = textColor,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
        )
    }
}

// ==========================================
// TAB 0: HARDWARE CONTROLS & TRACE INSPECTOR
// ==========================================

@Composable
private fun HardwareTab(
    state: FrogUiState,
    vm: FrogViewModel?,
    twoColumnControls: Boolean,
    compactPhone: Boolean,
    onRequestSpec: () -> Unit,
    onRequestStage: () -> Unit,
    onPendingMove: (Double) -> Unit,
    onConfirmScan: () -> Unit,
    onCopyCsv: (String) -> Unit
) {
    val spectrumFrame = state.latestSpectrum
    val bgFrame = state.backgroundSpectrum
    val bgMismatch = state.subtractBackground && bgFrame != null &&
        (bgFrame.integrationMs != (state.integrationInput.toDoubleOrNull() ?: 0.0) ||
         bgFrame.averages != (state.averagesInput.toIntOrNull() ?: 0))
    val spectrumValues = if (state.subtractBackground && spectrumFrame != null && bgFrame != null &&
        spectrumFrame.integrationMs == bgFrame.integrationMs && spectrumFrame.averages == bgFrame.averages) {
        DoubleArray(spectrumFrame.counts.size) { i -> (spectrumFrame.counts[i] - bgFrame.counts[i]).coerceAtLeast(0.0) }
    } else spectrumFrame?.counts

    // Spectrometer Control Card
    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.elevatedCardColors(containerColor = Color(0xFF111C33))
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("USB2000+ Spectrometer", style = MaterialTheme.typography.titleMedium, color = Color(0xFFE8EFFF))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onRequestSpec, modifier = Modifier.weight(1f)) {
                    Text(if (state.specConnected) "USB2000+ Ready" else "Connect Spec")
                }
                Button(onClick = { vm?.acquireTestSpectrum() }, enabled = state.specConnected, modifier = Modifier.weight(1f)) {
                    Text("Test Spectrum")
                }
                Button(onClick = { vm?.toggleLiveSpectrum() }, enabled = state.specConnected, modifier = Modifier.weight(1f)) {
                    Text(if (state.liveSpectrum) "Stop Live" else "Live")
                }
            }
            ResponsivePair(
                twoColumnControls,
                first = { NumberInput("Integration (ms)", state.integrationInput) { vm?.updateHardwareInputs(integration = it) } },
                second = { NumberInput("Averages (1–100)", state.averagesInput) { vm?.updateHardwareInputs(averages = it) } }
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = { vm?.captureBackground() }, enabled = state.specConnected) { Text("Capture Background") }
                Spacer(Modifier.width(8.dp))
                Checkbox(checked = state.subtractBackground, onCheckedChange = { vm?.updateHardwareInputs(subtract = it) })
                Text("Subtract Background", color = Color(0xFFDBE7FA))
            }
            if (bgMismatch) {
                Text("⚠️ Background settings mismatch current acquisition parameters.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            } else {
                Text(
                    text = if (state.backgroundSpectrum == null) "No background captured" else "Background captured · matching acquisition settings active",
                    color = Color(0xFF9FC2FF),
                    style = MaterialTheme.typography.bodySmall
                )
            }
            ResponsivePair(
                twoColumnControls,
                first = {
                    OutlinedTextField(
                        value = state.wavelengthMinInput,
                        onValueChange = { vm?.updateHardwareInputs(wavelengthMin = it) },
                        label = { Text("λ min nm") },
                        placeholder = { Text("Auto") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                    )
                },
                second = {
                    OutlinedTextField(
                        value = state.wavelengthMaxInput,
                        onValueChange = { vm?.updateHardwareInputs(wavelengthMax = it) },
                        label = { Text("λ max nm") },
                        placeholder = { Text("Auto") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                    )
                }
            )
        }
    }

    // Stage Control Card
    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.elevatedCardColors(containerColor = Color(0xFF111C33))
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("SmarAct MCS Delay Stage", style = MaterialTheme.typography.titleMedium, color = Color(0xFFE8EFFF))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = onRequestStage, modifier = Modifier.weight(1f)) {
                    Text(if (state.stageConnected) "Stage Connected" else "Connect Stage")
                }
                Text(
                    text = state.stagePositionNm?.let { "${String.format(Locale.US, "%.6f", it / 1e6)} mm" } ?: "Position unavailable",
                    color = Color(0xFFDBE7FA),
                    modifier = Modifier.weight(1f)
                )
            }
            Text(
                text = if (state.stageMoving) "● Moving" else if (state.stageConnected) "● Stationary" else "● Unknown",
                color = if (state.stageMoving) Color(0xFFFFC45C) else Color(0xFF9FC2FF)
            )
            ResponsivePair(
                twoColumnControls,
                first = { NumberInput("Absolute Target (mm)", state.targetPositionInput) { vm?.updateHardwareInputs(target = it) } },
                second = {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Button(enabled = state.stageConnected && !state.isHardwareScanning, onClick = { state.targetPositionInput.toDoubleOrNull()?.let(onPendingMove) }, modifier = Modifier.weight(1f)) {
                            Text("Move Target")
                        }
                        OutlinedButton(enabled = state.stageConnected && !state.isHardwareScanning, onClick = { onPendingMove(0.0) }, modifier = Modifier.weight(1f)) {
                            Text("Go to 0")
                        }
                    }
                }
            )
        }
    }

    // Hardware Scan Settings Card
    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.elevatedCardColors(containerColor = Color(0xFF111C33))
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Automated FROG Hardware Scan", style = MaterialTheme.typography.titleMedium, color = Color(0xFFE8EFFF))
            ResponsivePair(
                twoColumnControls,
                first = { NumberInput("Range ± µm", state.scanRangeInput) { vm?.updateHardwareInputs(range = it) } },
                second = { NumberInput("Step µm", state.scanStepInput) { vm?.updateHardwareInputs(step = it) } }
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    enabled = state.specConnected && state.stageConnected && !state.isHardwareScanning,
                    onClick = onConfirmScan,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Start Scan")
                }
                OutlinedButton(
                    enabled = state.isHardwareScanning,
                    onClick = { vm?.stopHardwareScan() },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Stop Scan")
                }
            }
            if (state.isHardwareScanning) {
                LinearProgressIndicator(
                    progress = { if (state.scanPointCount == 0) 0f else state.hardwareTrace.size.toFloat() / state.scanPointCount },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }

    // Measured Hardware FROG Trace Inspector
    if (state.hardwareTrace.isNotEmpty()) {
        ElevatedCard(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.elevatedCardColors(containerColor = Color(0xFF111C33))
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Measured FROG Trace · ${state.hardwareTrace.size} spectra", style = MaterialTheme.typography.titleMedium, color = Color(0xFFDBE7FA))
                    OutlinedButton(onClick = { vm?.exportHardwareTraceCsv()?.let(onCopyCsv) }) {
                        Text("Export CSV")
                    }
                }
                val trace = state.hardwareTrace
                val matrix = trace.map { it.displayCounts }.toTypedArray()
                val center = state.scanCenterNm ?: trace.map { it.positionNm }.average().toLong()
                val toFs = 2.0e6 / FrogMath.C_NM_PER_FS
                val xMin = (trace.first().positionNm - center) * toFs
                val xMax = (trace.last().positionNm - center) * toFs
                val waves = trace.first().wavelengthsNm

                HeatmapCanvas(
                    matrix = matrix,
                    modifier = Modifier.fillMaxWidth().height(if (compactPhone) 190.dp else 240.dp),
                    colorMap = state.selectedColorMap,
                    xAxisLabel = "Delay (fs)",
                    yAxisLabel = "Wavelength (nm)",
                    xMin = xMin,
                    xMax = xMax,
                    yMin = waves.first(),
                    yMax = waves.last()
                )

                Text(
                    text = "Captured point ${state.selectedHardwarePoint + 1}/${trace.size} · position ${String.format(Locale.US, "%.6f", trace.getOrNull(state.selectedHardwarePoint)?.positionMm ?: 0.0)} mm",
                    color = Color(0xFF9FC2FF)
                )
                Slider(
                    value = state.selectedHardwarePoint.coerceAtLeast(0).toFloat(),
                    onValueChange = { vm?.selectHardwarePoint(it.toInt()) },
                    valueRange = 0f..(trace.lastIndex.toFloat().coerceAtLeast(0.01f)),
                    steps = (trace.size - 2).coerceAtLeast(0)
                )

                val point = trace.getOrNull(state.selectedHardwarePoint)
                LinePlotCanvas(
                    values = point?.displayCounts,
                    xValues = point?.wavelengthsNm,
                    modifier = Modifier.fillMaxWidth().height(140.dp),
                    xAxisLabel = "Wavelength (nm)",
                    yAxisLabel = "Counts"
                )
                Text(
                    text = "Peak detector ${point?.peakDetectorCounts ?: 0} · retries ${point?.retries ?: 0}${if (point?.nearSaturation == true) " · NEAR SATURATION ⚠️" else ""}",
                    color = if (point?.nearSaturation == true) MaterialTheme.colorScheme.error else Color(0xFF9FC2FF),
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
    }

    // Spectrum Display Card
    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.elevatedCardColors(containerColor = Color(0xFF111C33))
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Single / Live Spectrum", style = MaterialTheme.typography.titleMedium, color = Color(0xFFDBE7FA))
            LinePlotCanvas(
                values = spectrumValues,
                xAxisLabel = "Wavelength (nm)",
                yAxisLabel = "Counts",
                xValues = state.latestSpectrum?.wavelengthsNm,
                xMin = state.wavelengthMinInput.toDoubleOrNull(),
                xMax = state.wavelengthMaxInput.toDoubleOrNull(),
                modifier = Modifier.fillMaxWidth().height(if (compactPhone) 160.dp else 200.dp)
            )
        }
    }
}

// ==========================================
// TAB 1: SIMULATED PULSE & TRACE GENERATOR
// ==========================================

@Composable
private fun SimulationTab(
    state: FrogUiState,
    vm: FrogViewModel?,
    twoColumnControls: Boolean,
    compactPhone: Boolean,
    onCopyCsv: (String) -> Unit
) {
    // Presets Card
    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.elevatedCardColors(containerColor = Color(0xFF111C33))
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Pulse Simulation Presets", style = MaterialTheme.typography.titleMedium, color = Color(0xFFE8EFFF))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(onClick = { vm?.applyPreset("clean") }, modifier = Modifier.weight(1f)) { Text("Clean 30fs") }
                OutlinedButton(onClick = { vm?.applyPreset("chirped") }, modifier = Modifier.weight(1f)) { Text("Chirped Pulse") }
                OutlinedButton(onClick = { vm?.applyPreset("glass") }, modifier = Modifier.weight(1f)) { Text("10mm BK7") }
            }
        }
    }

    // Parameters Card
    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.elevatedCardColors(containerColor = Color(0xFF111C33))
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Pulse & Dispersion Parameters", style = MaterialTheme.typography.titleMedium, color = Color(0xFFE8EFFF))
            ResponsivePair(
                twoColumnControls,
                first = {
                    SelectionInput(
                        label = "FROG Geometry",
                        selected = state.geometry.name,
                        options = FrogGeometry.entries.map { it.name to it.label },
                        onSelected = { name -> FrogGeometry.entries.firstOrNull { it.name == name }?.let { vm?.setGeometry(it) } }
                    )
                },
                second = {
                    SelectionInput(
                        label = "FFT Grid Size",
                        selected = state.simGridSize.toString(),
                        options = listOf("64" to "64 × 64", "128" to "128 × 128", "256" to "256 × 256"),
                        onSelected = { vm?.updateSimulationInputs(grid = it.toInt()) }
                    )
                }
            )
            ResponsivePair(
                twoColumnControls,
                first = { NumberInput("Pulse FWHM (fs)", state.simDurationInput) { vm?.updateSimulationInputs(duration = it) } },
                second = { NumberInput("Center λ (nm)", state.simWavelengthInput) { vm?.updateSimulationInputs(wavelength = it) } }
            )
            ResponsivePair(
                twoColumnControls,
                first = { NumberInput("GDD (fs²)", state.simGddInput) { vm?.updateSimulationInputs(gdd = it) } },
                second = { NumberInput("TOD (fs³)", state.simTodInput) { vm?.updateSimulationInputs(tod = it) } }
            )
            ResponsivePair(
                twoColumnControls,
                first = { NumberInput("FOD (fs⁴)", state.simFodInput) { vm?.updateSimulationInputs(fod = it) } },
                second = { NumberInput("Gate FWHM (fs)", state.simGateWidthInput) { vm?.updateSimulationInputs(gateWidth = it) } }
            )
            ResponsivePair(
                twoColumnControls,
                first = {
                    SelectionInput(
                        label = "Optical Material",
                        selected = state.simMaterial,
                        options = listOf(
                            "none" to "None", "bk7" to "N-BK7", "sf10" to "SF10", "sf11" to "N-SF11",
                            "silica" to "Fused silica", "sapphire" to "Sapphire (ordinary)", "caf2" to "CaF₂",
                            "mgf2" to "MgF₂ (ordinary)", "lif" to "LiF"
                        ),
                        onSelected = { vm?.updateSimulationInputs(material = it) }
                    )
                },
                second = { NumberInput("Material Thickness (mm)", state.simThicknessInput) { vm?.updateSimulationInputs(thickness = it) } }
            )
            ResponsivePair(
                twoColumnControls,
                first = { NumberInput("Noise (% of peak)", state.simNoiseInput) { vm?.updateSimulationInputs(noise = it) } },
                second = {
                    SelectionInput(
                        label = "Heatmap Colormap",
                        selected = state.selectedColorMap,
                        options = listOf(
                            "jet" to "Jet (Rainbow)",
                            "viridis" to "Viridis",
                            "magma" to "Magma",
                            "thermal" to "Thermal",
                            "grayscale" to "Grayscale"
                        ),
                        onSelected = { vm?.setColorMap(it) }
                    )
                }
            )

            Text(
                text = "Material Dispersion GDD / TOD / FOD: ${"%.1f".format(state.simMaterialDispersion.gddFs2)} / ${"%.1f".format(state.simMaterialDispersion.todFs3)} / ${"%.1f".format(state.simMaterialDispersion.fodFs4)}",
                color = Color(0xFFB7C8E4),
                style = MaterialTheme.typography.bodySmall
            )
            if (state.simMaterialDispersion.warning.isNotBlank()) {
                Text(state.simMaterialDispersion.warning, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }

            Button(onClick = { vm?.generateSimulation() }, modifier = Modifier.fillMaxWidth()) {
                Text("Generate Simulated FROG Trace")
            }
            Text(state.simSamplingInfo, color = Color(0xFF9FC2FF), style = MaterialTheme.typography.bodySmall)
        }
    }

    // Simulated Heatmap Card
    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.elevatedCardColors(containerColor = Color(0xFF111C33))
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Simulated FROG Trace · Delay vs Frequency", style = MaterialTheme.typography.titleMedium, color = Color(0xFFDBE7FA))
            HeatmapCanvas(
                matrix = state.simTrace,
                modifier = Modifier.fillMaxWidth().height(if (compactPhone) 200.dp else 280.dp),
                colorMap = state.selectedColorMap,
                xAxisLabel = "Delay (fs)",
                yAxisLabel = "Relative frequency (1/fs)",
                xMin = -(state.simGridSize / 2.0) * state.dtFs,
                xMax = (state.simGridSize / 2.0 - 1.0) * state.dtFs,
                yMin = -0.5 / state.dtFs,
                yMax = 0.5 / state.dtFs
            )
            Button(
                onClick = { vm?.exportSimulatedTraceCsv()?.let(onCopyCsv) },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Copy Trace to Clipboard")
            }
        }
    }
}

// ==========================================
// TAB 2: RETRIEVAL ALGORITHMS & DIAGNOSTICS
// ==========================================

@Composable
private fun RetrievalTab(
    state: FrogUiState,
    vm: FrogViewModel?,
    twoColumnControls: Boolean,
    compactPhone: Boolean,
    onCopyCsv: (String) -> Unit,
    onExportPdf: () -> Unit = {}
) {
    val dispersion = state.retrievedSpectrumMetrics.dispersion
    val traceSize = state.inputTrace?.size ?: 1
    val traceDelayMin = -(traceSize / 2.0) * state.dtFs
    val traceDelayMax = (traceSize / 2.0 - 1.0) * state.dtFs
    val traceFrequencyMin = -0.5 / state.dtFs
    val traceFrequencyMax = 0.5 / state.dtFs

    val temporalPhase = state.retrievedField?.let(FrogMath::temporalPhase)

    // Retrieval Settings Card
    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.elevatedCardColors(containerColor = Color(0xFF111C33))
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Phase Retrieval Settings", style = MaterialTheme.typography.titleMedium, color = Color(0xFFE8EFFF))
            ResponsivePair(
                twoColumnControls,
                first = {
                    SelectionInput(
                        label = "Retrieval Algorithm",
                        selected = state.retrievalAlgorithm,
                        options = listOf(
                            "pcgp" to "PCGP (Principal Component - Fast)",
                            "gp" to "Generalized Projection (GP)",
                            "spsa" to "SPSA / Adam Optimization"
                        ),
                        onSelected = { vm?.setRetrievalAlgorithm(it) }
                    )
                },
                second = {
                    SelectionInput(
                        label = "Initial Field Guess",
                        selected = state.retrievalInitial,
                        options = listOf(
                            "flat" to "Flat Phase + Gaussian Envelope",
                            "random" to "Random Phase + Gaussian Envelope",
                            "noise" to "Random Complex Noise"
                        ),
                        onSelected = { vm?.setRetrievalSettings(it, state.retrievalThresholdInput, state.retrievalPlateauInput, state.retrievalMaxIterationsInput) }
                    )
                }
            )
            ResponsivePair(
                twoColumnControls,
                first = {
                    NumberInput("Target Error Threshold", state.retrievalThresholdInput) {
                        vm?.setRetrievalSettings(state.retrievalInitial, it, state.retrievalPlateauInput, state.retrievalMaxIterationsInput)
                    }
                },
                second = {
                    NumberInput("Plateau Improvement (%)", state.retrievalPlateauInput) {
                        vm?.setRetrievalSettings(state.retrievalInitial, state.retrievalThresholdInput, it, state.retrievalMaxIterationsInput)
                    }
                }
            )
            ResponsivePair(
                twoColumnControls,
                first = {
                    NumberInput("Max Iterations", state.retrievalMaxIterationsInput) {
                        vm?.setRetrievalSettings(state.retrievalInitial, state.retrievalThresholdInput, state.retrievalPlateauInput, it)
                    }
                },
                second = {
                    SelectionInput(
                        label = "Run Stop Mode",
                        selected = state.retrievalRunMode,
                        options = listOf("auto" to "Auto Stop on Target Error", "manual" to "Manual Control"),
                        onSelected = { vm?.setRetrievalRunMode(it) }
                    )
                }
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { vm?.startRetrieval() }, enabled = !state.isRetrieving, modifier = Modifier.weight(1f)) {
                    Text("Start Retrieval")
                }
                OutlinedButton(onClick = { vm?.stopRetrieval() }, enabled = state.isRetrieving, modifier = Modifier.weight(1f)) {
                    Text("Stop")
                }
            }
            OutlinedButton(onClick = { vm?.resetRetrieval() }, modifier = Modifier.fillMaxWidth()) {
                Text("Reset Retrieval Results")
            }
        }
    }

    // Retrieval Metrics Summary Card
    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.elevatedCardColors(containerColor = Color(0xFF111C33))
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Reconstructed Metrics", style = MaterialTheme.typography.titleMedium, color = Color(0xFFE8EFFF))

            ResponsivePair(
                true,
                first = { CompactMetric("Iteration / Limit", "${state.iteration} / ${state.retrievalMaxIterationsInput}") },
                second = { CompactMetric("Normalized Trace Error", state.traceError?.let { "%.4f".format(it) } ?: "—") }
            )
            ResponsivePair(
                true,
                first = { CompactMetric("Pulse FWHM / FTL", "${state.retrievedFwhmFs?.let { "%.1f".format(it) } ?: "—"} / ${state.retrievedFtlFwhmFs?.let { "%.1f".format(it) } ?: "—"} fs") },
                second = { CompactMetric("Correlation FWHM", state.correlationFwhmFs?.let { "%.1f fs".format(it) } ?: "—") }
            )
            ResponsivePair(
                true,
                first = { CompactMetric("Spectral Bandwidth", state.retrievedSpectrumMetrics.bandwidthNm?.let { "%.2f nm".format(it) } ?: "—") },
                second = { CompactMetric("Center Wavelength", state.retrievedSpectrumMetrics.centerWavelengthNm?.let { "%.2f nm".format(it) } ?: "—") }
            )
            CompactMetric(
                label = "Retrieved GDD / TOD / FOD",
                value = dispersion?.takeIf { it.valid }?.let { "%.1f / %.1f / %.1f fs² / fs³ / fs⁴".format(it.gddFs2, it.todFs3, it.fodFs4) } ?: "—",
                modifier = Modifier.fillMaxWidth()
            )
            if (dispersion != null && !dispersion.valid) {
                Text("Dispersion fit unavailable: ${dispersion.reason}", color = Color(0xFFB7C8E4), style = MaterialTheme.typography.bodySmall)
            }
        }
    }

    // Input & Reconstructed Heatmaps Card
    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.elevatedCardColors(containerColor = Color(0xFF111C33))
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Input FROG Trace", color = Color(0xFFDBE7FA), style = MaterialTheme.typography.titleSmall)
            HeatmapCanvas(
                matrix = state.inputTrace,
                modifier = Modifier.fillMaxWidth().height(if (compactPhone) 180.dp else 240.dp),
                colorMap = state.selectedColorMap,
                xAxisLabel = "Delay (fs)",
                yAxisLabel = "Relative frequency (1/fs)",
                xMin = traceDelayMin,
                xMax = traceDelayMax,
                yMin = traceFrequencyMin,
                yMax = traceFrequencyMax
            )

            Text("Reconstructed FROG Trace", color = Color(0xFFDBE7FA), style = MaterialTheme.typography.titleSmall)
            HeatmapCanvas(
                matrix = state.reconstructedTrace,
                modifier = Modifier.fillMaxWidth().height(if (compactPhone) 180.dp else 240.dp),
                colorMap = state.selectedColorMap,
                xAxisLabel = "Delay (fs)",
                yAxisLabel = "Relative frequency (1/fs)",
                xMin = traceDelayMin,
                xMax = traceDelayMax,
                yMin = traceFrequencyMin,
                yMax = traceFrequencyMax
            )

            Text("Signed Residual · Input − Reconstruction", color = Color(0xFFDBE7FA), style = MaterialTheme.typography.titleSmall)
            ResidualHeatmapCanvas(
                input = state.inputTrace,
                reconstructed = state.reconstructedTrace,
                modifier = Modifier.fillMaxWidth().height(if (compactPhone) 170.dp else 210.dp),
                xAxisLabel = "Delay (fs)",
                yAxisLabel = "Relative frequency (1/fs)",
                xMin = traceDelayMin,
                xMax = traceDelayMax,
                yMin = traceFrequencyMin,
                yMax = traceFrequencyMax
            )
        }
    }

    // Pulse Intensity & Error Plots Card
    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.elevatedCardColors(containerColor = Color(0xFF111C33))
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Retrieved Pulse Intensity & Phase $\\phi(t)$ (Blue = Actual, Green = FTL, Amber = Phase)", color = Color(0xFFDBE7FA), style = MaterialTheme.typography.titleSmall)
            LinePlotCanvas(
                values = state.retrievedField?.map { it.abs2() }?.toDoubleArray(),
                comparisonValues = state.retrievedField?.let(FrogMath::transformLimitedIntensity),
                phaseValues = temporalPhase,
                modifier = Modifier.fillMaxWidth().height(150.dp),
                xAxisLabel = "Time (fs)",
                yAxisLabel = "Intensity / Phase",
                xMin = traceDelayMin,
                xMax = traceDelayMax
            )

            Text("Retrieval Error History vs Iteration", color = Color(0xFFDBE7FA), style = MaterialTheme.typography.titleSmall)
            LinePlotCanvas(
                values = state.errorHistory.takeIf { it.isNotEmpty() }?.toDoubleArray(),
                color = Color(0xFFFFAE63),
                modifier = Modifier.fillMaxWidth().height(140.dp),
                xAxisLabel = "Iteration",
                yAxisLabel = "Error",
                xMin = 1.0,
                xMax = maxOf(2, state.errorHistory.size).toDouble()
            )
        }
    }

    // Export Actions Card at Bottom of Retrieval Page
    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.elevatedCardColors(containerColor = Color(0xFF111C33))
    ) {
        Row(
            modifier = Modifier.padding(12.dp).fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = { vm?.exportRetrievalCsv()?.let(onCopyCsv) },
                modifier = Modifier.weight(1f)
            ) {
                Text("Export CSV")
            }
            Button(
                onClick = onExportPdf,
                modifier = Modifier.weight(1f)
            ) {
                Text("Export PDF Report")
            }
        }
    }
}

// ==========================================
// TAB 3: HELP & HARDWARE SPECS
// ==========================================

@Composable
private fun HelpTab() {
    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.elevatedCardColors(containerColor = Color(0xFF111C33))
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("FROG Studio Architecture & Help", style = MaterialTheme.typography.titleMedium, color = Color(0xFFE8EFFF))
            Text(
                text = """
                    • Hardware Integration:
                      - Spectrometer: Ocean Optics USB2000+ (VID 0x2457 / PID 0x101E) connected directly via Android UsbManager bulk endpoints. Reads EEPROM calibration coefficients automatically.
                      - Delay Stage: SmarAct MCS linear positioner connected via USB-to-UART adapter (115200 8N1). High-precision sub-micron step control.

                    • Simulation Engine:
                      - Full spectral phase modeling including GDD (fs²), TOD (fs³), and FOD (fs⁴).
                      - Built-in Sellmeier material dispersion curves for N-BK7, Fused Silica, SF10, SF11, Sapphire, CaF₂, MgF₂, and LiF.
                      - Supports SHG, PG, SD, TPA, and X-FROG geometries.

                    • Phase Retrieval Algorithms:
                      - Principal Component Generalized Projections (PCGP) for ultra-fast quadratic convergence.
                      - Generalized Projections (GP) running on Dispatchers.Default with fast FFT calculations.
                      - SPSA / Adam optimization for non-convex loss surfaces.
                      - Integrated spectral phase polynomial fitting for retrieved GDD, TOD, and FOD dispersion values.
                """.trimIndent(),
                color = Color(0xFFB7C8E4),
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}

// ==========================================
// REUSABLE INPUT COMPONENTS & PREVIEWS
// ==========================================

@Composable
private fun ResponsivePair(
    twoColumns: Boolean,
    first: @Composable () -> Unit,
    second: @Composable () -> Unit
) {
    if (twoColumns) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(modifier = Modifier.weight(1f)) { first() }
            Box(modifier = Modifier.weight(1f)) { second() }
        }
    } else {
        first()
        second()
    }
}

@Composable
private fun CompactMetric(label: String, value: String, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(containerColor = Color(0xFF182645))
    ) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)) {
            Text(label, color = Color(0xFFB7C8E4), style = MaterialTheme.typography.labelSmall)
            Text(value, color = Color(0xFF9DF7D9), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun NumberInput(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    onValueChange: (String) -> Unit
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        singleLine = true,
        modifier = modifier.fillMaxWidth()
    )
}

@Composable
private fun SelectionInput(
    label: String,
    selected: String,
    options: List<Pair<String, String>>,
    modifier: Modifier = Modifier,
    onSelected: (String) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val selectedLabel = options.firstOrNull { it.first == selected }?.second ?: selected
    Column(modifier = modifier) {
        Text(label, color = Color(0xFFB7C8E4), style = MaterialTheme.typography.labelMedium)
        Spacer(Modifier.height(2.dp))
        Box {
            OutlinedButton(onClick = { expanded = true }, modifier = Modifier.fillMaxWidth()) {
                Text(selectedLabel, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                options.forEach { (value, title) ->
                    DropdownMenuItem(
                        text = { Text(title) },
                        onClick = {
                            expanded = false
                            onSelected(value)
                        }
                    )
                }
            }
        }
    }
}

@Preview(name = "FROG Studio App Dark", showBackground = true)
@Composable
private fun FrogStudioAppPreview() {
    MaterialTheme(colorScheme = darkColorScheme()) {
        FrogStudioContent(
            state = FrogUiState(
                specConnected = true,
                stageConnected = true,
                stagePositionNm = 1250000L,
                statusMessage = "Spectrometer and stage ready for acquisition."
            ),
            vm = null
        )
    }
}
