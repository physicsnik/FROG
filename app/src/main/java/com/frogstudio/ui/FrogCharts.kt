package com.frogstudio.ui

import android.graphics.Paint
import android.graphics.RectF
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.frogstudio.core.FrogColor
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max

private data class PlotBounds(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
)

private fun drawCompactAxes(
    canvas: android.graphics.Canvas,
    bounds: PlotBounds,
    density: Float,
    xAxisLabel: String,
    yAxisLabel: String,
    xMin: Double,
    xMax: Double,
    yMin: Double,
    yMax: Double
) {
    val textSize = 9f * density
    val tickSize = 3f * density
    val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.rgb(190, 207, 232)
        this.textSize = textSize
    }
    val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.rgb(112, 137, 172)
        strokeWidth = density
        style = Paint.Style.STROKE
    }
    canvas.drawRect(RectF(bounds.left, bounds.top, bounds.right, bounds.bottom), linePaint)

    labelPaint.textAlign = Paint.Align.CENTER
    for (i in 0..2) {
        val fraction = i / 2f
        val x = bounds.left + fraction * (bounds.right - bounds.left)
        canvas.drawLine(x, bounds.bottom, x, bounds.bottom + tickSize, linePaint)
        val value = xMin + (xMax - xMin) * fraction
        canvas.drawText(formatAxisValue(value), x, bounds.bottom + 13f * density, labelPaint)
    }
    canvas.drawText(
        xAxisLabel,
        (bounds.left + bounds.right) / 2f,
        bounds.bottom + 26f * density,
        labelPaint
    )

    labelPaint.textAlign = Paint.Align.RIGHT
    for (i in 0..2) {
        val fraction = i / 2f
        val y = bounds.bottom - fraction * (bounds.bottom - bounds.top)
        canvas.drawLine(bounds.left - tickSize, y, bounds.left, y, linePaint)
        val value = yMin + (yMax - yMin) * fraction
        canvas.drawText(formatAxisValue(value), bounds.left - 5f * density, y + textSize * .35f, labelPaint)
    }

    canvas.save()
    canvas.rotate(-90f, 9f * density, (bounds.top + bounds.bottom) / 2f)
    labelPaint.textAlign = Paint.Align.CENTER
    canvas.drawText(yAxisLabel, 9f * density, (bounds.top + bounds.bottom) / 2f, labelPaint)
    canvas.restore()
}

private fun formatAxisValue(value: Double): String = when {
    !value.isFinite() -> "—"
    value == 0.0 -> "0"
    abs(value) >= 1000.0 -> String.format(Locale.US, "%.0f", value)
    abs(value) >= 100.0 -> String.format(Locale.US, "%.0f", value)
    abs(value) >= 10.0 -> String.format(Locale.US, "%.1f", value)
    abs(value) >= 1.0 -> String.format(Locale.US, "%.2f", value)
    abs(value) >= .01 -> String.format(Locale.US, "%.3f", value)
    else -> String.format(Locale.US, "%.1e", value)
}

private fun axisBounds(width: Float, height: Float, density: Float): PlotBounds =
    PlotBounds(
        left = 43f * density,
        top = 7f * density,
        right = (width - 7f * density).coerceAtLeast(44f * density),
        bottom = (height - 35f * density).coerceAtLeast(8f * density)
    )

@Composable
fun HeatmapCanvas(
    matrix: Array<DoubleArray>?,
    modifier: Modifier = Modifier
        .fillMaxWidth()
        .height(220.dp)
        .background(Color(0xFF081124)),
    colorMap: String = "jet",
    xAxisLabel: String = "Delay (fs)",
    yAxisLabel: String = "Frequency (1/fs)",
    xMin: Double = 0.0,
    xMax: Double = ((matrix?.size ?: 1) - 1).toDouble(),
    yMin: Double = 0.0,
    yMax: Double = ((matrix?.firstOrNull()?.size ?: 1) - 1).toDouble()
) {
    val density = LocalDensity.current.density
    var scale by remember { mutableFloatStateOf(1f) }
    var panOffset by remember { mutableStateOf(Offset.Zero) }

    val bitmap = remember(matrix, colorMap) {
        if (matrix.isNullOrEmpty() || matrix[0].isEmpty()) return@remember null
        val nd = matrix.size
        val nf = matrix[0].size
        var peak = 0.0
        for (row in matrix) for (value in row) if (value > peak) peak = value
        val denom = max(peak, 1e-12)
        val pixels = IntArray(nd * nf)
        for (d in 0 until nd) {
            val row = matrix[d]
            for (k in 0 until nf) {
                val yIdx = nf - 1 - k
                pixels[yIdx * nd + d] = FrogColor.argb(row[k] / denom, colorMap)
            }
        }
        val bmp = android.graphics.Bitmap.createBitmap(nd, nf, android.graphics.Bitmap.Config.ARGB_8888)
        bmp.setPixels(pixels, 0, nd, 0, 0, nd, nf)
        bmp.asImageBitmap()
    }

    Canvas(
        modifier = modifier.pointerInput(Unit) {
            detectTransformGestures { _, pan, zoom, _ ->
                scale = (scale * zoom).coerceIn(1f, 5f)
                if (scale == 1f) {
                    panOffset = Offset.Zero
                } else {
                    val maxPan = 150f * (scale - 1f)
                    panOffset = Offset(
                        (panOffset.x + pan.x).coerceIn(-maxPan, maxPan),
                        (panOffset.y + pan.y).coerceIn(-maxPan, maxPan)
                    )
                }
            }
        }
    ) {
        val bounds = axisBounds(size.width, size.height, density)
        clipRect(bounds.left, bounds.top, bounds.right, bounds.bottom) {
            bitmap?.let {
                val targetW = (bounds.right - bounds.left) * scale
                val targetH = (bounds.bottom - bounds.top) * scale
                val startX = bounds.left + (bounds.right - bounds.left - targetW) / 2f + panOffset.x
                val startY = bounds.top + (bounds.bottom - bounds.top - targetH) / 2f + panOffset.y
                drawImage(
                    image = it,
                    dstOffset = IntOffset(startX.toInt(), startY.toInt()),
                    dstSize = IntSize(targetW.toInt().coerceAtLeast(1), targetH.toInt().coerceAtLeast(1))
                )
            }
        }
        drawCompactAxes(
            drawContext.canvas.nativeCanvas,
            bounds,
            density,
            xAxisLabel,
            yAxisLabel,
            xMin,
            xMax,
            yMin,
            yMax
        )
    }
}

@Composable
fun ResidualHeatmapCanvas(
    input: Array<DoubleArray>?,
    reconstructed: Array<DoubleArray>?,
    modifier: Modifier = Modifier
        .fillMaxWidth()
        .height(220.dp)
        .background(Color(0xFF081124)),
    xAxisLabel: String = "Delay (fs)",
    yAxisLabel: String = "Frequency (1/fs)",
    xMin: Double = 0.0,
    xMax: Double = ((input?.size ?: 1) - 1).toDouble(),
    yMin: Double = 0.0,
    yMax: Double = ((input?.firstOrNull()?.size ?: 1) - 1).toDouble()
) {
    val density = LocalDensity.current.density
    var scale by remember { mutableFloatStateOf(1f) }
    var panOffset by remember { mutableStateOf(Offset.Zero) }

    val bitmap = remember(input, reconstructed) {
        if (input.isNullOrEmpty() || reconstructed.isNullOrEmpty() || input[0].isEmpty() || reconstructed[0].isEmpty()) return@remember null
        val rows = minOf(input.size, reconstructed.size)
        val cols = minOf(input[0].size, reconstructed[0].size)
        var dot = 0.0
        var denominator = 0.0
        for (d in 0 until rows) for (k in 0 until cols) {
            dot += input[d][k] * reconstructed[d][k]
            denominator += reconstructed[d][k] * reconstructed[d][k]
        }
        val scaleFactor = dot / max(denominator, 1e-12)
        var peak = 1e-12
        for (d in 0 until rows) for (k in 0 until cols) {
            peak = max(peak, abs(input[d][k] - scaleFactor * reconstructed[d][k]))
        }
        val pixels = IntArray(rows * cols)
        for (d in 0 until rows) {
            val inRow = input[d]
            val recRow = reconstructed[d]
            for (k in 0 until cols) {
                val residual = ((inRow[k] - scaleFactor * recRow[k]) / peak).coerceIn(-1.0, 1.0)
                val strength = abs(residual).toFloat()
                val color = if (residual >= 0.0) {
                    android.graphics.Color.rgb(35 + (220 * strength).toInt(), 45, 70)
                } else {
                    android.graphics.Color.rgb(35, 75 + (160 * strength).toInt(), 110 + (140 * strength).toInt())
                }
                val yIdx = cols - 1 - k
                pixels[yIdx * rows + d] = color
            }
        }
        val bmp = android.graphics.Bitmap.createBitmap(rows, cols, android.graphics.Bitmap.Config.ARGB_8888)
        bmp.setPixels(pixels, 0, rows, 0, 0, rows, cols)
        bmp.asImageBitmap()
    }

    Canvas(
        modifier = modifier.pointerInput(Unit) {
            detectTransformGestures { _, pan, zoom, _ ->
                scale = (scale * zoom).coerceIn(1f, 5f)
                if (scale == 1f) {
                    panOffset = Offset.Zero
                } else {
                    val maxPan = 150f * (scale - 1f)
                    panOffset = Offset(
                        (panOffset.x + pan.x).coerceIn(-maxPan, maxPan),
                        (panOffset.y + pan.y).coerceIn(-maxPan, maxPan)
                    )
                }
            }
        }
    ) {
        val bounds = axisBounds(size.width, size.height, density)
        clipRect(bounds.left, bounds.top, bounds.right, bounds.bottom) {
            bitmap?.let {
                val targetW = (bounds.right - bounds.left) * scale
                val targetH = (bounds.bottom - bounds.top) * scale
                val startX = bounds.left + (bounds.right - bounds.left - targetW) / 2f + panOffset.x
                val startY = bounds.top + (bounds.bottom - bounds.top - targetH) / 2f + panOffset.y
                drawImage(
                    image = it,
                    dstOffset = IntOffset(startX.toInt(), startY.toInt()),
                    dstSize = IntSize(targetW.toInt().coerceAtLeast(1), targetH.toInt().coerceAtLeast(1))
                )
            }
        }
        drawCompactAxes(
            drawContext.canvas.nativeCanvas,
            bounds,
            density,
            xAxisLabel,
            yAxisLabel,
            xMin,
            xMax,
            yMin,
            yMax
        )
    }
}

@Composable
fun LinePlotCanvas(
    values: DoubleArray?,
    color: Color = Color(0xFF61AAFF),
    modifier: Modifier = Modifier
        .fillMaxWidth()
        .height(160.dp)
        .background(Color(0xFF081124)),
    comparisonValues: DoubleArray? = null,
    comparisonColor: Color = Color(0xFF7CE5A1),
    phaseValues: DoubleArray? = null,
    phaseColor: Color = Color(0xFFFFB74D),
    xAxisLabel: String = "Sample",
    yAxisLabel: String = "Intensity",
    xValues: DoubleArray? = null,
    xMin: Double? = null,
    xMax: Double? = null
) {
    val density = LocalDensity.current.density
    Canvas(modifier = modifier) {
        val bounds = axisBounds(size.width, size.height, density)
        val source = values?.takeIf { it.size >= 2 }
        val allValues = if (source == null || comparisonValues == null) source else source + comparisonValues
        val minValue = allValues?.minOrNull() ?: 0.0
        val maxValue = max(allValues?.maxOrNull() ?: 1.0, minValue + 1e-9)
        val validX = xValues?.takeIf { source != null && it.size == source.size }
        val horizontalMin = xMin ?: validX?.minOrNull() ?: 0.0
        val horizontalMax = xMax ?: validX?.maxOrNull() ?: ((source?.size ?: 1) - 1).toDouble()
        val safeHorizontalMax = max(horizontalMax, horizontalMin + 1e-9)

        fun drawSeries(series: DoubleArray, seriesColor: Color, isPhase: Boolean = false) {
            if (series.size < 2) return
            val path = Path()
            var hasPoint = false

            val validPhase = if (isPhase) series.filter { it.isFinite() }.toDoubleArray() else DoubleArray(0)
            val pMin = if (isPhase && validPhase.isNotEmpty()) validPhase.minOrNull() ?: -3.14 else 0.0
            val pMax = if (isPhase && validPhase.isNotEmpty()) max(validPhase.maxOrNull() ?: 3.14, pMin + 1e-3) else 1.0

            series.forEachIndexed { index, value ->
                if (!value.isFinite()) {
                    hasPoint = false
                } else {
                    val xValue = if (validX != null && index < validX.size) validX[index] else {
                        horizontalMin + (safeHorizontalMax - horizontalMin) * index / (series.size - 1)
                    }
                    val xFraction = ((xValue - horizontalMin) / (safeHorizontalMax - horizontalMin)).toFloat()
                    val yFraction = if (isPhase) {
                        ((value - pMin) / (pMax - pMin)).toFloat()
                    } else {
                        ((value - minValue) / (maxValue - minValue)).toFloat()
                    }
                    val x = bounds.left + xFraction * (bounds.right - bounds.left)
                    val y = bounds.bottom - yFraction * (bounds.bottom - bounds.top)
                    if (!hasPoint) path.moveTo(x, y) else path.lineTo(x, y)
                    hasPoint = true
                }
            }
            drawPath(path, color = seriesColor, style = Stroke(width = if (isPhase) 1.8f * density else 2f * density))
        }

        clipRect(bounds.left, bounds.top, bounds.right, bounds.bottom) {
            source?.let { drawSeries(it, color) }
            comparisonValues?.let { drawSeries(it, comparisonColor) }
            phaseValues?.let { drawSeries(it, phaseColor, isPhase = true) }
        }

        drawCompactAxes(
            drawContext.canvas.nativeCanvas,
            bounds,
            density,
            xAxisLabel,
            yAxisLabel,
            horizontalMin,
            safeHorizontalMax,
            minValue,
            maxValue
        )
    }
}
