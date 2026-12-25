package com.leonpin.core.text

import com.leonpin.core.model.TextMotionEffect
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TextAnimationEvaluatorTest {

    @Test
    fun `NONE effect or zero intensity returns neutral state`() {
        assertEquals(TextAnimState(), TextAnimationEvaluator.evaluate(TextMotionEffect.NONE, 1f, 0.35f))
        for (effect in TextMotionEffect.entries) {
            assertEquals(TextAnimState(), TextAnimationEvaluator.evaluate(effect, 0f, 0.42f))
        }
    }

    @Test
    fun `all effects are strictly periodic across progress 0 and 1 and handle wraparound`() {
        for (effect in TextMotionEffect.entries) {
            val at0 = TextAnimationEvaluator.evaluate(effect, 0.75f, 0f)
            val at1 = TextAnimationEvaluator.evaluate(effect, 0.75f, 1f)
            val atNeg = TextAnimationEvaluator.evaluate(effect, 0.75f, -0.25f)
            val atPos = TextAnimationEvaluator.evaluate(effect, 0.75f, 0.75f)

            assertAnimStateClose(at0, at1, "Periodicity for $effect")
            assertAnimStateClose(atNeg, atPos, "Negative wrap for $effect")
        }
    }

    @Test
    fun `each non-NONE effect produces distinct non-trivial motion`() {
        for (effect in TextMotionEffect.entries) {
            if (effect == TextMotionEffect.NONE) continue
            val samples = (0 until 12).map { i ->
                TextAnimationEvaluator.evaluate(effect, 0.8f, i / 12f)
            }
            assertTrue(
                samples.any { it != TextAnimState() },
                "Effect $effect should deviate from neutral state",
            )
            assertTrue(
                samples.all { it.alpha in 0f..1f && it.glowAlpha in 0f..1f && it.scale > 0f },
                "Effect $effect should keep valid alpha/glow/scale bounds",
            )
        }

        val glow = TextAnimationEvaluator.evaluate(TextMotionEffect.GLOW, 1f, 0.25f)
        assertTrue(glow.glowAlpha > 0.5f)

        val trail = TextAnimationEvaluator.evaluate(TextMotionEffect.TRAIL, 0.8f, 0.1f)
        assertTrue(trail.trailCount >= 2)
    }

    private fun assertAnimStateClose(a: TextAnimState, b: TextAnimState, msg: String) {
        assertEquals(a.offsetXRatio, b.offsetXRatio, 1e-4f, "$msg offsetXRatio")
        assertEquals(a.offsetYRatio, b.offsetYRatio, 1e-4f, "$msg offsetYRatio")
        assertEquals(a.scale, b.scale, 1e-4f, "$msg scale")
        assertEquals(a.rotationDeg, b.rotationDeg, 1e-3f, "$msg rotationDeg")
        assertEquals(a.alpha, b.alpha, 1e-4f, "$msg alpha")
        assertEquals(a.glowAlpha, b.glowAlpha, 1e-4f, "$msg glowAlpha")
        assertEquals(a.trailCount, b.trailCount, "$msg trailCount")
        assertEquals(a.trailStepX, b.trailStepX, 1e-4f, "$msg trailStepX")
        assertEquals(a.trailStepY, b.trailStepY, 1e-4f, "$msg trailStepY")
    }
}
