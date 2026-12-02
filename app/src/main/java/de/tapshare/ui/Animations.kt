package de.tapshare.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.tapshare.nearby.Phase
import kotlinx.coroutines.delay

/**
 * Hero graphic at the top of the status card.
 *
 * - IDLE: our phone with calm radar rings ("bereit").
 * - Handshake: a second phone slides in, both touch, faster rings at the contact point.
 * - CONNECTED: rings fade out, a badge pops up at the contact point and a check mark is drawn.
 */
@Composable
fun TapHero(phase: Phase, modifier: Modifier = Modifier) {
    val primary = MaterialTheme.colorScheme.primary
    val onPrimary = MaterialTheme.colorScheme.onPrimary
    val outline = MaterialTheme.colorScheme.onPrimaryContainer

    val together = phase != Phase.IDLE
    val connected = phase == Phase.CONNECTED

    val approach by animateFloatAsState(
        targetValue = if (together) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessLow),
        label = "approach",
    )
    val ringsAlpha by animateFloatAsState(
        targetValue = if (connected) 0f else 1f,
        animationSpec = tween(500),
        label = "ringsAlpha",
    )

    val badge = remember { Animatable(0f) }
    val check = remember { Animatable(0f) }
    LaunchedEffect(connected) {
        if (connected) {
            badge.snapTo(0f)
            check.snapTo(0f)
            badge.animateTo(1f, spring(dampingRatio = 0.5f, stiffness = Spring.StiffnessMediumLow))
        } else {
            badge.animateTo(0f, tween(200))
            check.snapTo(0f)
        }
    }
    LaunchedEffect(connected) {
        if (connected) {
            delay(150)
            check.animateTo(1f, tween(450, easing = FastOutSlowInEasing))
        }
    }

    val infinite = rememberInfiniteTransition(label = "pulse")
    val slowPulse by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(2400, easing = LinearEasing)),
        label = "slowPulse",
    )
    val fastPulse by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1100, easing = LinearEasing)),
        label = "fastPulse",
    )

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(150.dp),
    ) {
        val phoneW = 44.dp.toPx()
        val phoneH = 80.dp.toPx()
        val gap = 3.dp.toPx()
        val cx = size.width / 2f
        val cy = size.height / 2f

        // Our phone: centred when idle, moves left to make room for the other one.
        val ownX = lerp(0f, -(phoneW / 2f + gap), approach)
        // Other phone: slides in from the right.
        val peerX = lerp(size.width * 0.45f, phoneW / 2f + gap, approach)

        // Rings: around our phone when idle, around the contact point when touching.
        val ringCenter = Offset(cx, cy)
        val pulse = if (together) fastPulse else slowPulse
        val ringStart = lerp(phoneH * 0.55f, phoneW * 1.1f, approach)
        val ringSpan = lerp(34.dp.toPx(), 60.dp.toPx(), approach)
        if (ringsAlpha > 0f) {
            repeat(3) { i ->
                val p = (pulse + i / 3f) % 1f
                drawCircle(
                    color = primary,
                    radius = ringStart + p * ringSpan,
                    center = ringCenter,
                    alpha = (1f - p) * 0.45f * ringsAlpha,
                    style = Stroke(width = 2.dp.toPx()),
                )
            }
        }

        drawPhone(Offset(cx + ownX, cy), phoneW, phoneH, outline, primary, alpha = 1f)
        if (approach > 0.01f) {
            drawPhone(Offset(cx + peerX, cy), phoneW, phoneH, outline, primary, alpha = approach.coerceIn(0f, 1f))
        }

        // Success badge with a drawn check mark at the contact point.
        if (badge.value > 0.01f) {
            val r = 22.dp.toPx() * badge.value
            val badgeCenter = Offset(cx, cy - phoneH / 2f - 4.dp.toPx())
            drawCircle(color = primary, radius = r, center = badgeCenter)
            if (check.value > 0f) {
                drawCheck(badgeCenter, 22.dp.toPx(), check.value, onPrimary)
            }
        }
    }
}

private fun DrawScope.drawPhone(center: Offset, w: Float, h: Float, outline: Color, fill: Color, alpha: Float) {
    val topLeft = Offset(center.x - w / 2f, center.y - h / 2f)
    val corner = CornerRadius(10.dp.toPx())
    drawRoundRect(color = fill, topLeft = topLeft, size = Size(w, h), cornerRadius = corner, alpha = 0.14f * alpha)
    drawRoundRect(
        color = outline,
        topLeft = topLeft,
        size = Size(w, h),
        cornerRadius = corner,
        alpha = alpha,
        style = Stroke(width = 2.5.dp.toPx()),
    )
    // Speaker slit.
    drawLine(
        color = outline,
        start = Offset(center.x - w * 0.15f, topLeft.y + 7.dp.toPx()),
        end = Offset(center.x + w * 0.15f, topLeft.y + 7.dp.toPx()),
        strokeWidth = 2.dp.toPx(),
        cap = StrokeCap.Round,
        alpha = alpha,
    )
}

private fun DrawScope.drawCheck(center: Offset, radius: Float, progress: Float, color: Color) {
    val path = Path().apply {
        moveTo(center.x - radius * 0.42f, center.y + radius * 0.02f)
        lineTo(center.x - radius * 0.12f, center.y + radius * 0.32f)
        lineTo(center.x + radius * 0.45f, center.y - radius * 0.30f)
    }
    val measure = PathMeasure().apply { setPath(path, false) }
    val segment = Path()
    measure.getSegment(0f, measure.length * progress, segment, true)
    drawPath(
        path = segment,
        color = color,
        style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
    )
}

/**
 * NameDrop-like glow that washes down from the top edge of the screen at the moment of
 * NFC contact. Drawn on top of the UI; does not intercept touches.
 */
@Composable
fun ContactGlow(phase: Phase) {
    val progress = remember { Animatable(1f) }
    var previous by remember { mutableStateOf(phase) }
    LaunchedEffect(phase) {
        val contact = previous == Phase.IDLE && phase != Phase.IDLE
        previous = phase
        if (contact) {
            progress.snapTo(0f)
            progress.animateTo(1f, tween(1200, easing = FastOutSlowInEasing))
        }
    }
    if (progress.value >= 1f) return

    val color = MaterialTheme.colorScheme.primary
    Canvas(modifier = Modifier.fillMaxSize()) {
        val p = progress.value
        val fade = 1f - p
        drawRect(
            brush = Brush.radialGradient(
                colors = listOf(
                    color.copy(alpha = 0.50f * fade),
                    color.copy(alpha = 0.18f * fade),
                    Color.Transparent,
                ),
                center = Offset(size.width / 2f, 0f),
                radius = size.maxDimension * (0.15f + 1.1f * p),
            ),
        )
    }
}

/** PIN digits that pop in one after another. */
@Composable
fun AnimatedPin(pin: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        pin.forEachIndexed { index, digit ->
            key(pin, index) {
                val anim = remember { Animatable(0f) }
                LaunchedEffect(Unit) {
                    delay(index * 90L)
                    anim.animateTo(1f, spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMediumLow))
                }
                Box(
                    modifier = Modifier
                        .graphicsLayer {
                            val v = anim.value
                            alpha = v.coerceIn(0f, 1f)
                            scaleX = 0.6f + 0.4f * v
                            scaleY = 0.6f + 0.4f * v
                            translationY = (1f - v) * 24.dp.toPx()
                        }
                        .size(width = 52.dp, height = 64.dp)
                        .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(14.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        digit.toString(),
                        style = MaterialTheme.typography.displaySmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
    }
}

private fun lerp(start: Float, stop: Float, fraction: Float): Float = start + (stop - start) * fraction
