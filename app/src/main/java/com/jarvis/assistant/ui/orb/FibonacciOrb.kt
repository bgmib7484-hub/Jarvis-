package com.jarvis.assistant.ui.orb

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import com.jarvis.assistant.data.OrbState
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure monochrome 3D Fibonacci sphere orb with 700 golden-angle points.
 * Uses pre-allocated FloatArrays and withFrameNanos for low-CPU 60fps rendering.
 */
object FibonacciSphereGeometry {
    const val POINT_COUNT = 700
    private val GOLDEN_ANGLE = PI * (3.0 - sqrt(5.0))

    fun generateUnitSphere(): FloatArray {
        val coords = FloatArray(POINT_COUNT * 3)
        for (i in 0 until POINT_COUNT) {
            val y = 1.0 - (i.toDouble() / (POINT_COUNT - 1).toDouble()) * 2.0
            val ringRadius = sqrt((1.0 - y * y).coerceAtLeast(0.0))
            val theta = GOLDEN_ANGLE * i
            val base = i * 3
            coords[base] = (cos(theta) * ringRadius).toFloat()
            coords[base + 1] = y.toFloat()
            coords[base + 2] = (sin(theta) * ringRadius).toFloat()
        }
        return coords
    }
}

private class OrbFrameBuffers(pointCount: Int) {
    val baseCoords = FibonacciSphereGeometry.generateUnitSphere()
    val phases = FloatArray(pointCount) { i -> (i * 0.6180339f) % (2f * PI.toFloat()) }
    val projX = FloatArray(pointCount)
    val projY = FloatArray(pointCount)
    val projZ = FloatArray(pointCount)
    val dotRadii = FloatArray(pointCount)
    val dotAlphas = FloatArray(pointCount)
    val order = IntArray(pointCount) { it }

    fun sortBackToFront() {
        // Insertion sort is cache-friendly and fast for nearly coherent depth arrays (700 items)
        for (i in 1 until order.size) {
            val key = order[i]
            val keyZ = projZ[key]
            var j = i - 1
            while (j >= 0 && projZ[order[j]] > keyZ) {
                order[j + 1] = order[j]
                j--
            }
            order[j + 1] = key
        }
    }
}

@Composable
fun FibonacciOrb(
    orbState: OrbState,
    audioLevel: Float,
    contentDescriptionText: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val foregroundColor = MaterialTheme.colorScheme.onBackground
    val farColor = lerp(MaterialTheme.colorScheme.background, foregroundColor, 0.28f)
    val nearColor = foregroundColor

    val buffers = remember { OrbFrameBuffers(FibonacciSphereGeometry.POINT_COUNT) }
    val interactionSource = remember { MutableInteractionSource() }

    var angleY by remember { mutableFloatStateOf(0.45f) }
    var angleX by remember { mutableFloatStateOf(0.26f) }
    var timeSec by remember { mutableFloatStateOf(0f) }
    var smoothedAudio by remember { mutableFloatStateOf(0f) }
    var stateOpacity by remember { mutableFloatStateOf(0.42f) }
    var spherePulse by remember { mutableFloatStateOf(1f) }
    var dotScale by remember { mutableFloatStateOf(1f) }

    LaunchedEffect(orbState) {
        var lastNanos = 0L
        while (true) {
            withFrameNanos { frameNanos ->
                val dt = if (lastNanos == 0L) {
                    0.016f
                } else {
                    ((frameNanos - lastNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)
                }
                lastNanos = frameNanos
                timeSec += dt

                val clampedAudio = audioLevel.coerceIn(0f, 1f)
                val attack = if (clampedAudio > smoothedAudio) 16f else 6f
                smoothedAudio += (clampedAudio - smoothedAudio) * (attack * dt).coerceIn(0f, 1f)

                val targetYSpeed: Float
                val targetXSpeed: Float
                val targetOpacity: Float
                val targetSpherePulse: Float
                val targetDotScale: Float

                when (orbState) {
                    OrbState.STANDBY -> {
                        targetYSpeed = 0.20f
                        targetXSpeed = 0.05f
                        targetOpacity = 0.42f
                        targetSpherePulse = 1f + sin(timeSec * 1.15f) * 0.025f
                        targetDotScale = 0.96f
                    }
                    OrbState.LISTENING -> {
                        targetYSpeed = 0.42f + smoothedAudio * 0.35f
                        targetXSpeed = 0.11f
                        targetOpacity = 0.92f
                        targetSpherePulse = 1.03f + smoothedAudio * 0.12f
                        targetDotScale = 1.04f + smoothedAudio * 0.28f
                    }
                    OrbState.THINKING -> {
                        targetYSpeed = 1.65f
                        targetXSpeed = 0.48f
                        targetOpacity = 0.85f
                        targetSpherePulse = 0.95f + sin(timeSec * 3.8f) * 0.03f
                        targetDotScale = 0.68f
                    }
                    OrbState.SPEAKING -> {
                        targetYSpeed = 0.62f + smoothedAudio * 0.45f
                        targetXSpeed = 0.16f + smoothedAudio * 0.12f
                        targetOpacity = 1.0f
                        targetSpherePulse = 1.04f + smoothedAudio * 0.22f
                        targetDotScale = 1.08f + smoothedAudio * 0.62f
                    }
                }

                angleY = (angleY + targetYSpeed * dt) % (2f * PI.toFloat())
                angleX = (angleX + targetXSpeed * dt) % (2f * PI.toFloat())

                val blend = (7f * dt).coerceIn(0f, 1f)
                stateOpacity += (targetOpacity - stateOpacity) * blend
                spherePulse += (targetSpherePulse - spherePulse) * (12f * dt).coerceIn(0f, 1f)
                dotScale += (targetDotScale - dotScale) * (12f * dt).coerceIn(0f, 1f)
            }
        }
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .aspectRatio(1f)
            .testTag("fibonacci_orb")
            .semantics {
                contentDescription = contentDescriptionText
                role = Role.Button
            }
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            )
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val cx = size.width * 0.5f
            val cy = size.height * 0.5f
            val baseRadius = size.minDimension * 0.34f * spherePulse

            val cosY = cos(angleY)
            val sinY = sin(angleY)
            val cosX = cos(angleX)
            val sinX = sin(angleX)

            val coords = buffers.baseCoords
            val phases = buffers.phases
            val projX = buffers.projX
            val projY = buffers.projY
            val projZ = buffers.projZ
            val dotRadii = buffers.dotRadii
            val dotAlphas = buffers.dotAlphas
            val count = FibonacciSphereGeometry.POINT_COUNT
            val cameraDistance = 3.1f
            val baseDotPx = (size.minDimension / 215f).coerceAtLeast(1.2f)

            val isListening = orbState == OrbState.LISTENING
            val isSpeaking = orbState == OrbState.SPEAKING
            val isThinking = orbState == OrbState.THINKING

            for (i in 0 until count) {
                val idx = i * 3
                var x = coords[idx]
                var y = coords[idx + 1]
                var z = coords[idx + 2]

                // Outward audio-reactive displacement
                if (isListening && smoothedAudio > 0.01f) {
                    val ripple = sin(timeSec * 8f + phases[i] + y * 5f) * 0.5f + 0.5f
                    val push = 1f + smoothedAudio * (0.06f + 0.14f * ripple)
                    x *= push
                    y *= push
                    z *= push
                } else if (isSpeaking && smoothedAudio > 0.01f) {
                    val wave = sin(timeSec * 10f + phases[i] * 2f + x * 3f) * 0.5f + 0.5f
                    val push = 1f + smoothedAudio * (0.08f + 0.16f * wave)
                    x *= push
                    y *= push
                    z *= push
                } else if (isThinking) {
                    val wobble = 1f + sin(timeSec * 5f + phases[i]) * 0.028f
                    x *= wobble
                    y *= wobble
                    z *= wobble
                }

                // Rotate around Y axis then X axis
                val xr = x * cosY + z * sinY
                val zr = -x * sinY + z * cosY
                val yr = y * cosX - zr * sinX
                val zrr = y * sinX + zr * cosX

                val perspective = cameraDistance / (cameraDistance - zrr)
                projX[i] = cx + xr * baseRadius * perspective
                projY[i] = cy + yr * baseRadius * perspective
                projZ[i] = zrr

                // Normalized depth 0 (far) .. 1 (near)
                val depth = ((zrr + 1.25f) / 2.5f).coerceIn(0f, 1f)
                dotRadii[i] = baseDotPx * (0.48f + depth * 1.15f) * dotScale
                dotAlphas[i] = ((0.22f + depth * 0.78f) * stateOpacity).coerceIn(0.08f, 1f)
            }

            buffers.sortBackToFront()

            val order = buffers.order
            for (k in 0 until count) {
                val i = order[k]
                val depth = ((projZ[i] + 1.25f) / 2.5f).coerceIn(0f, 1f)
                val dotColor: Color = lerp(farColor, nearColor, depth).copy(alpha = dotAlphas[i])
                drawCircle(
                    color = dotColor,
                    radius = dotRadii[i],
                    center = Offset(projX[i], projY[i])
                )
            }
        }
    }
}
