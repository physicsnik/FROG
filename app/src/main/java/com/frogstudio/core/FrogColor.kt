package com.frogstudio.core

import android.graphics.Color
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

object FrogColor {
    private val lut: IntArray by lazy {
        IntArray(4096) { i ->
            val v = (i / 4095.0).pow(0.48)
            val hue = (235.0 - 220.0 * v).toFloat()
            val sat = 0.95f
            val light = (0.12 + 0.50 * v).toFloat()
            hslToArgb(hue, sat, light)
        }
    }

    fun argb(value: Double): Int {
        val clamped = max(0.0, min(1.0, value))
        val idx = (clamped * 4095.0).toInt()
        return lut[idx]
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
