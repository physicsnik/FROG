package com.frogstudio

import com.frogstudio.core.Complex
import com.frogstudio.core.FrogGeometry
import com.frogstudio.core.FrogMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FrogMathTest {

    @Test
    fun simulationProducesNormalizedTrace() {
        val (trace, dt) = FrogMath.simulate(n = 32, durationFs = 30.0, gddFs2 = 100.0, mode = FrogGeometry.SHG)
        assertEquals(32, trace.size)
        assertEquals(32, trace[0].size)
        assertTrue(dt > 0.0)
        val maxVal = trace.maxOf { row -> row.maxOrNull() ?: 0.0 }
        assertEquals(1.0, maxVal, 1e-9)
    }

    @Test
    fun complexOperationsAreCorrect() {
        val a = Complex(3.0, 4.0)
        val b = Complex(1.0, 2.0)

        val sum = a + b
        assertEquals(4.0, sum.re, 1e-9)
        assertEquals(6.0, sum.im, 1e-9)

        val abs2 = a.abs2()
        assertEquals(25.0, abs2, 1e-9)

        val abs = a.abs()
        assertEquals(5.0, abs, 1e-9)

        val prod = a * b
        assertEquals(-5.0, prod.re, 1e-9)
        assertEquals(10.0, prod.im, 1e-9)
    }

    @Test
    fun materialDispersionCalculatesCorrectGdd() {
        val dispersion = FrogMath.materialDispersion("bk7", thicknessMm = 10.0, wavelengthNm = 800.0)
        assertTrue(dispersion.gddFs2 > 0.0)
        assertEquals("", dispersion.warning)
    }

    @Test
    fun fieldInitializationProducesNonEmptyArray() {
        val field = FrogMath.initializeField(64, flatPhase = true)
        assertEquals(64, field.size)
        assertNotNull(field[32])
        assertTrue(field[32].abs2() > 0.0)
    }

    @Test
    fun pcgpRetrievalConvergesAndCentersTrace() {
        val (trace, dt) = FrogMath.simulate(n = 64, durationFs = 30.0, gddFs2 = 100.0, mode = FrogGeometry.SHG)
        var field = FrogMath.initializeField(trace, "flat")
        var err = Double.POSITIVE_INFINITY
        repeat(25) {
            val (nextField, error, _) = FrogMath.pcgpStep(field, trace, dt, FrogGeometry.SHG)
            field = nextField
            err = error
        }
        assertTrue("PCGP error should be < 0.08 after 25 iterations, was $err", err < 0.08)

        val reconstructed = FrogMath.normalize(FrogMath.frogTrace(field, dt, FrogGeometry.SHG))
        var maxVal = 0.0
        var maxK = 0
        for (d in reconstructed.indices) {
            for (k in reconstructed[d].indices) {
                if (reconstructed[d][k] > maxVal) {
                    maxVal = reconstructed[d][k]
                    maxK = k
                }
            }
        }
        assertTrue("Reconstructed peak frequency row should be centered near 32, was $maxK", kotlin.math.abs(maxK - 32) <= 2)
    }
}
