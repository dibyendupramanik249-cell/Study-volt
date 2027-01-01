package com.example

import com.example.remote.PointerMotionEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PointerMotionEngineTest {

    @Test
    fun slowMicroMoveIsDampedComparedToFastFlick() {
        val slowEngine = PointerMotionEngine()
        val fastEngine = PointerMotionEngine()

        // Slow: 2 px over 40 ms -> 0.05 px/ms
        val slowDelta = slowEngine.processDelta(
            rawDxPx = 2f,
            rawDyPx = 0f,
            dtMs = 40L,
            sensitivity = 1.0f,
            rttLatencyMs = 8L,
            accelerationStrength = 1.0f
        )

        // Fast: 40 px over 8 ms -> 5.0 px/ms (after two samples to warm EMA)
        fastEngine.processDelta(40f, 0f, 8L, sensitivity = 1.0f, rttLatencyMs = 8L, accelerationStrength = 1.0f)
        val fastDelta = fastEngine.processDelta(40f, 0f, 8L, sensitivity = 1.0f, rttLatencyMs = 8L, accelerationStrength = 1.0f)

        val slowRatio = slowDelta.dx / 2f
        val fastRatio = fastDelta.dx / 40f
        assertTrue("Expected fast flick gain ($fastRatio) > slow micro gain ($slowRatio)", fastRatio > slowRatio)
    }

    @Test
    fun higherAccelerationStrengthIncreasesFastSwipeGain() {
        val lowAccel = PointerMotionEngine()
        val highAccel = PointerMotionEngine()

        lowAccel.processDelta(32f, 0f, 8L, sensitivity = 1.0f, rttLatencyMs = 5L, accelerationStrength = 0.5f)
        val lowResult = lowAccel.processDelta(32f, 0f, 8L, sensitivity = 1.0f, rttLatencyMs = 5L, accelerationStrength = 0.5f)

        highAccel.processDelta(32f, 0f, 8L, sensitivity = 1.0f, rttLatencyMs = 5L, accelerationStrength = 1.7f)
        val highResult = highAccel.processDelta(32f, 0f, 8L, sensitivity = 1.0f, rttLatencyMs = 5L, accelerationStrength = 1.7f)

        assertTrue("Expected high accel (${highResult.dx}) > low accel (${lowResult.dx})", highResult.dx > lowResult.dx)
    }

    @Test
    fun subPixelRemaindersAccumulateCleanly() {
        val engine = PointerMotionEngine()
        var totalX = 0
        repeat(10) {
            val delta = engine.processDelta(
                rawDxPx = 0.4f,
                rawDyPx = 0f,
                dtMs = 16L,
                sensitivity = 1.0f,
                rttLatencyMs = 10L,
                accelerationStrength = 1.0f
            )
            totalX += delta.dx
        }
        assertTrue("Expected sub-pixel accumulation to emit positive total movement, got $totalX", totalX >= 1)
    }

    @Test
    fun highRttAppliesGentleDamping() {
        val lowRttEngine = PointerMotionEngine()
        val highRttEngine = PointerMotionEngine()

        val lowRtt = lowRttEngine.processDelta(18f, 0f, 12L, sensitivity = 1.2f, rttLatencyMs = 8L, accelerationStrength = 1.0f)
        val highRtt = highRttEngine.processDelta(18f, 0f, 12L, sensitivity = 1.2f, rttLatencyMs = 120L, accelerationStrength = 1.0f)

        assertTrue("Expected high RTT (${highRtt.dx}) <= low RTT (${lowRtt.dx})", highRtt.dx <= lowRtt.dx)
    }

    @Test
    fun processScrollScalesWithScrollSpeedAndInvertsVerticalAxis() {
        val slowEngine = PointerMotionEngine()
        val fastEngine = PointerMotionEngine()

        // Dragging finger down (+20 px) produces negative wheel delta (scrolls down)
        val (_, slowV) = slowEngine.processScroll(rawDxPx = 0f, rawDyPx = 20f, scrollSpeed = 0.5f)
        val (_, fastV) = fastEngine.processScroll(rawDxPx = 0f, rawDyPx = 20f, scrollSpeed = 2.0f)

        assertTrue("Expected negative vertical wheel delta for downward drag, got $slowV", slowV < 0)
        assertTrue("Expected fast scroll (|$fastV|) > slow scroll (|$slowV|)", -fastV > -slowV)
    }

    @Test
    fun resetClearsAccumulatorsAndVelocity() {
        val engine = PointerMotionEngine()
        engine.processDelta(0.5f, 0.5f, 16L, sensitivity = 1.0f, rttLatencyMs = 5L)
        engine.processScroll(1f, 1f, scrollSpeed = 1.0f)

        engine.reset()

        val tiny = engine.processDelta(0.001f, 0f, 16L, sensitivity = 1.0f, rttLatencyMs = 5L)
        assertEquals(0, tiny.dx)
        assertEquals(0, tiny.dy)
        val (hx, hy) = engine.processScroll(0f, 0f, scrollSpeed = 1.0f)
        assertEquals(0, hx)
        assertEquals(0, hy)
    }
}
