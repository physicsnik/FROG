package com.frogstudio.core

import android.graphics.Color
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

object FrogColor {
    fun argb(value: Double, colorMap: String = "jet"): Int {
        val v = max(0.0, min(1.0, value))
        return when (colorMap.lowercase()) {
            "viridis" -> viridis(v)
            "magma" -> magma(v)
            "thermal" -> thermal(v)
            "grayscale" -> grayscale(v)
            else -> jet(v)
        }
    }

    private fun jet(v: Double): Int {
        val gam = v.pow(0.5)
        val hue = (235.0 - 225.0 * gam).toFloat()
        val sat = 0.95f
        val light = (0.12 + 0.50 * gam).toFloat()
        return hslToArgb(hue, sat, light)
    }

    private fun viridis(v: Double): Int {
        val r = (0.28 + 0.70 * v.pow(1.8)).coerceIn(0.0, 1.0)
        val g = (0.12 + 0.85 * v.pow(0.8)).coerceIn(0.0, 1.0)
        val b = (0.40 + 0.55 * v - 0.70 * v.pow(2.0)).coerceIn(0.0, 1.0)
        return Color.argb(255, (r * 255).toInt(), (g * 255).toInt(), (b * 255).toInt())
    }

    private fun magma(v: Double): Int {
        val r = (0.05 + 0.93 * v.pow(0.7)).coerceIn(0.0, 1.0)
        val g = (0.02 + 0.78 * v.pow(2.2)).coerceIn(0.0, 1.0)
        val b = (0.15 + 0.80 * v.pow(0.5) - 0.75 * v.pow(2.0)).coerceIn(0.0, 1.0)
        return Color.argb(255, (r * 255).toInt(), (g * 255).toInt(), (b * 255).toInt())
    }

    private fun thermal(v: Double): Int {
        val r = (1.5 * v - 0.5).coerceIn(0.0, 1.0)
        val g = if (v < 0.5) (2.0 * v).coerceIn(0.0, 1.0) else (2.0 - 2.0 * v).coerceIn(0.0, 1.0)
        val b = (1.0 - 2.0 * v).coerceIn(0.0, 1.0)
        return Color.argb(255, (r * 255).toInt(), (g * 255).toInt(), (b * 255).toInt())
    }

    private fun grayscale(v: Double): Int {
        val c = (v * 255).toInt().coerceIn(0, 255)
        return Color.argb(255, c, c, c)
    }

    private fun hslToArgb(h: Float, s: Float, l: Float): Int {
        val c = (1f - kotlin.math.abs(2f * l - 1f)) * s
        val x = c * (1f - kotlin.math.abs(((h / 60f) % 2f) - 1f))
        val m = l - c / 2f
        val (r1, g1, b1) = when {
            h < 60f -> Triple(c, x, 0f)
            h < 120f -> Triple(x, c, 0f)
            h < 180f -> Triple(0f, c, x)
            h < 240f -> Triple(0f, x, c)
            h < 300f -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        val r = ((r1 + m) * 255f).toInt().coerceIn(0, 255)
        val g = ((g1 + m) * 255f).toInt().coerceIn(0, 255)
        val b = ((b1 + m) * 255f).toInt().coerceIn(0, 255)
        return Color.argb(255, r, g, b)
    }
}
