package dev.graft.app.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

private fun resolve(c: Color, fallback: Color) = if (c == Color.Unspecified) fallback else c

/** A fat, rounded bar that fills with a spring and a soft highlight. Replaces `LinearProgressIndicator`. */
@Composable
fun ModernLinearProgress(
    progress: () -> Float,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    trackColor: Color = Color.Unspecified,
) {
    val fill = resolve(color, MaterialTheme.colorScheme.primary)
    val track = resolve(trackColor, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f))
    val shown by animateFloatAsState(
        progress().coerceIn(0f, 1f),
        spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessLow), label = "progress",
    )
    Box(modifier.height(6.dp).clip(CircleShape).background(track).drawBehind { drawFill(fill, 0f, shown) })
}

/** The same bar when the length of the work isn't known: a soft segment glides across. */
@Composable
fun ModernLinearProgress(
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    trackColor: Color = Color.Unspecified,
) {
    val fill = resolve(color, MaterialTheme.colorScheme.primary)
    val track = resolve(trackColor, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f))
    val t by rememberInfiniteTransition(label = "sweep").animateFloat(
        0f, 1f, infiniteRepeatable(tween(1600, easing = FastOutSlowInEasing)), label = "t",
    )
    Box(modifier.height(6.dp).clip(CircleShape).background(track).drawBehind {
        val len = 0.38f
        drawFill(fill, t * (1f + len) - len, t * (1f + len))
    })
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawFill(color: Color, from: Float, to: Float) {
    val start = (from.coerceAtLeast(0f)) * size.width
    val end = to.coerceAtMost(1f) * size.width
    if (end <= start) return
    val r = CornerRadius(size.height / 2)
    drawRoundRect(
        Brush.horizontalGradient(listOf(color.copy(alpha = 0.7f), color), startX = start, endX = end),
        topLeft = Offset(start, 0f), size = Size(end - start, size.height), cornerRadius = r,
    )
    drawRoundRect(Color.White.copy(alpha = 0.18f), topLeft = Offset(start, 0f), size = Size(end - start, size.height / 2), cornerRadius = r)
}

/** A round spinner with a rounded, breathing arc. Replaces `CircularProgressIndicator`. */
@Composable
fun ModernCircularProgress(
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    strokeWidth: Dp = 4.dp,
    trackColor: Color = Color.Unspecified,
) {
    val arc = resolve(color, MaterialTheme.colorScheme.primary)
    val track = resolve(trackColor, arc.copy(alpha = 0.16f))
    val transition = rememberInfiniteTransition(label = "spin")
    val turn by transition.animateFloat(0f, 360f, infiniteRepeatable(tween(1100, easing = LinearEasing)), label = "turn")
    val sweep by transition.animateFloat(
        50f, 250f, infiniteRepeatable(tween(900, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "sweep",
    )
    Canvas(modifier.size(40.dp)) {
        val w = strokeWidth.toPx()
        val box = Size(size.width - w, size.height - w)
        val corner = Offset(w / 2, w / 2)
        drawArc(track, 0f, 360f, false, corner, box, style = Stroke(w))
        rotate(turn) { drawArc(arc, -90f, sweep, false, corner, box, style = Stroke(w, cap = StrokeCap.Round)) }
    }
}
