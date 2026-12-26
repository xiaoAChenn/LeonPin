package com.leonpin.core.text

import com.leonpin.core.model.TextMotionEffect
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

data class TextAnimState(
    val offsetXRatio: Float = 0f,
    val offsetYRatio: Float = 0f,
    val scale: Float = 1f,
    val rotationDeg: Float = 0f,
    val alpha: Float = 1f,
    val glowAlpha: Float = 0f,
    val strokeBoost: Float = 0f,
    val trailCount: Int = 0,
    val trailStepX: Float = 0f,
    val trailStepY: Float = 0f,
)

object TextAnimationEvaluator {
    fun evaluate(
        effect: TextMotionEffect,
        intensity: Float,
        progress: Float,
    ): TextAnimState {
        if (effect == TextMotionEffect.NONE) return TextAnimState()

        val k = intensity.coerceIn(0f, 1f)
        if (k <= 0f) return TextAnimState()

        val p = ((progress % 1f) + 1f) % 1f
        val theta = 2.0 * PI * p
        val s1 = sin(theta).toFloat()
        val c1 = cos(theta).toFloat()

        return when (effect) {
            TextMotionEffect.NONE -> TextAnimState()

            TextMotionEffect.FADE_IN -> {
                val wave = 0.5f - 0.5f * c1
                TextAnimState(
                    alpha = (0.18f + 0.82f * wave * k + (1f - k) * 0.82f).coerceIn(0.15f, 1f),
                    offsetYRatio = (1f - wave) * 0.022f * k,
                )
            }

            TextMotionEffect.BOUNCE -> {
                val hop = kotlin.math.abs(s1)
                TextAnimState(
                    offsetYRatio = -0.042f * k * hop,
                    scale = 1f + 0.10f * k * (hop - 0.35f),
                )
            }

            TextMotionEffect.WEIGHT_WAVE -> {
                val pulse = 0.5f + 0.5f * s1
                TextAnimState(
                    scale = 1f + 0.06f * k * s1,
                    strokeBoost = pulse * k,
                )
            }

            TextMotionEffect.BREATHE -> TextAnimState(
                scale = 1f + 0.14f * k * s1,
                alpha = (1f - 0.18f * k * (0.5f - 0.5f * c1)).coerceIn(0.2f, 1f),
            )

            TextMotionEffect.SWAY -> TextAnimState(
                offsetXRatio = 0.025f * k * s1,
                rotationDeg = 8f * k * s1,
            )

            TextMotionEffect.GLOW -> TextAnimState(
                scale = 1f + 0.04f * k * s1,
                glowAlpha = ((0.25f + 0.75f * (0.5f + 0.5f * s1)) * k).coerceIn(0f, 1f),
            )

            TextMotionEffect.JITTER -> {
                val jx = (sin(3.0 * theta) * cos(5.0 * theta)).toFloat()
                val jy = (cos(4.0 * theta) * sin(7.0 * theta)).toFloat()
                val jr = sin(5.0 * theta).toFloat()
                TextAnimState(
                    offsetXRatio = 0.012f * k * jx,
                    offsetYRatio = 0.012f * k * jy,
                    rotationDeg = 2.8f * k * jr,
                )
            }

            TextMotionEffect.RIPPLE -> {
                val s2 = sin(2.0 * theta).toFloat()
                val c2 = cos(2.0 * theta).toFloat()
                TextAnimState(
                    offsetXRatio = 0.012f * k * s2,
                    offsetYRatio = 0.028f * k * s1,
                    scale = 1f + 0.06f * k * c2,
                    alpha = (1f - 0.12f * k * (0.5f - 0.5f * c1)).coerceIn(0.3f, 1f),
                )
            }

            TextMotionEffect.TRAIL -> TextAnimState(
                offsetXRatio = 0.035f * k * s1,
                offsetYRatio = 0.014f * k * c1,
                trailCount = (2 + (k * 3f).toInt()).coerceIn(1, 5),
                trailStepX = -0.018f * k * c1,
                trailStepY = 0.008f * k * s1,
            )

            TextMotionEffect.ORBIT -> TextAnimState(
                offsetXRatio = 0.045f * k * c1,
                offsetYRatio = 0.045f * k * s1,
                rotationDeg = 6f * k * s1,
            )
        }
    }
}
