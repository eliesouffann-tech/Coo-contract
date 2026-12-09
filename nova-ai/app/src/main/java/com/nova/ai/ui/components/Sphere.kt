package com.nova.ai.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.nova.ai.agents.SphereState
import com.nova.ai.ui.theme.NovaColors
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

data class SpherePalette(val core: Color, val glow: Color, val ring: Color)

fun paletteFor(s: SphereState): SpherePalette = when (s) {
    SphereState.IDLE -> SpherePalette(NovaColors.Electric, NovaColors.Purple, NovaColors.Cyan)
    SphereState.LISTENING -> SpherePalette(NovaColors.Cyan, NovaColors.Electric, NovaColors.Cyan)
    SphereState.SPEAKING -> SpherePalette(NovaColors.Magenta, NovaColors.Purple, NovaColors.Cyan)
    SphereState.THINKING, SphereState.PLANNING -> SpherePalette(NovaColors.Purple, NovaColors.Electric, NovaColors.Magenta)
    SphereState.EXECUTING -> SpherePalette(NovaColors.Electric, NovaColors.Cyan, NovaColors.Purple)
    SphereState.WAITING_APPROVAL -> SpherePalette(NovaColors.Warning, NovaColors.Purple, NovaColors.Warning)
    SphereState.COMPLETED -> SpherePalette(NovaColors.Success, NovaColors.Electric, NovaColors.Success)
    SphereState.ERROR -> SpherePalette(NovaColors.Danger, NovaColors.Purple, NovaColors.Danger)
    SphereState.OFFLINE -> SpherePalette(Color(0xFF59607A), Color(0xFF2A3050), Color(0xFF59607A))
}

/** Large animated AI sphere whose motion, colour and rings reflect the agent's real state and audio level. */
@Composable
fun NovaSphere(state: SphereState, level: Float, modifier: Modifier = Modifier, description: String = "") {
    val pal = paletteFor(state)
    val core by animateColorAsState(pal.core, tween(600), label = "core")
    val glow by animateColorAsState(pal.glow, tween(600), label = "glow")
    val ring by animateColorAsState(pal.ring, tween(600), label = "ring")
    val audio by animateFloatAsState(level, tween(120), label = "lvl")
    val inf = rememberInfiniteTransition(label = "sphere")
    val speed = when (state) { SphereState.THINKING, SphereState.PLANNING -> 2200; SphereState.EXECUTING -> 1600; SphereState.OFFLINE -> 9000; else -> 5200 }
    val rot by inf.animateFloat(0f, 360f, infiniteRepeatable(tween(speed, easing = LinearEasing)), label = "rot")
    val breath by inf.animateFloat(0.94f, 1.04f, infiniteRepeatable(tween(2400, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "breath")
    val pulse by inf.animateFloat(0f, 1f, infiniteRepeatable(tween(1800, easing = LinearEasing)), label = "pulse")

    Canvas(modifier.semantics { contentDescription = description }) {
        val c = Offset(size.width / 2, size.height / 2)
        val baseR = size.minDimension * 0.30f
        val reactive = when (state) { SphereState.LISTENING, SphereState.SPEAKING -> 1f + audio * 0.22f; else -> 1f }
        val r = baseR * breath * reactive

        // Outer glow
        drawCircle(Brush.radialGradient(listOf(glow.copy(alpha = 0.55f), glow.copy(alpha = 0.12f), Color.Transparent), c, r * 2.1f), r * 2.1f, c)
        // Expanding pulse rings while listening / waiting
        if (state == SphereState.LISTENING || state == SphereState.WAITING_APPROVAL || state == SphereState.SPEAKING) {
            for (k in 0..1) {
                val p = (pulse + k * 0.5f) % 1f
                drawCircle(ring.copy(alpha = (1f - p) * 0.5f), r * (1.05f + p * 0.9f), c, style = Stroke(width = 2.dp.toPx()))
            }
        }
        // Core sphere with highlight
        drawCircle(Brush.radialGradient(listOf(Color.White.copy(alpha = 0.95f), core, glow.copy(alpha = 0.9f), Color(0xFF0B1026)),
            Offset(c.x - r * 0.35f, c.y - r * 0.4f), r * 1.5f), r, c)
        // Orbiting arcs (faster when thinking/executing)
        val arcs = if (state == SphereState.THINKING || state == SphereState.PLANNING || state == SphereState.EXECUTING) 3 else 2
        for (i in 0 until arcs) {
            val start = rot * (if (i % 2 == 0) 1 else -1) + i * 120f
            drawArc(ring.copy(alpha = 0.75f), start, 70f + i * 20f, false,
                topLeft = Offset(c.x - r * (1.18f + i * 0.12f), c.y - r * (1.18f + i * 0.12f)),
                size = androidx.compose.ui.geometry.Size(r * 2 * (1.18f + i * 0.12f), r * 2 * (1.18f + i * 0.12f)),
                style = Stroke(width = (3 - i * 0.6f).dp.toPx(), cap = StrokeCap.Round))
        }
        // Particles
        for (i in 0 until 14) {
            val a = (rot / 180f * PI.toFloat()) + i * (2 * PI.toFloat() / 14)
            val rr = r * (1.45f + 0.12f * sin(a * 3 + pulse * 6.28f))
            drawCircle(ring.copy(alpha = 0.55f), 1.6.dp.toPx(), Offset(c.x + cos(a) * rr, c.y + sin(a) * rr))
        }
    }
}

/** Real-time audio waveform driven by the recognizer RMS / TTS progress level. */
@Composable
fun Waveform(level: Float, active: Boolean, modifier: Modifier = Modifier.fillMaxWidth().height(48.dp), color: Color = NovaColors.Cyan) {
    val bars = remember { mutableStateListOf<Float>().apply { repeat(40) { add(0.05f) } } }
    LaunchedEffect(level, active) {
        bars.removeAt(0)
        bars.add(if (active) (0.08f + level * 0.92f) else 0.05f)
    }
    Canvas(modifier) {
        val w = size.width / bars.size
        bars.forEachIndexed { i, v ->
            val h = (size.height * v).coerceAtLeast(2.dp.toPx())
            drawLine(color.copy(alpha = 0.35f + v * 0.65f), Offset(i * w + w / 2, size.height / 2 - h / 2), Offset(i * w + w / 2, size.height / 2 + h / 2),
                strokeWidth = (w * 0.55f), cap = StrokeCap.Round)
        }
    }
}

