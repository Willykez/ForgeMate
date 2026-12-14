package dev.graft.app.ui.navigation

// The press-and-drag tab behaviour below follows LiquidGlassBar (wzhdgithub, GPL-3.0-or-later,
// itself derived from KernelSU, Miuix and Kyant0/AndroidLiquidGlass). See NOTICE-GLASS.md.

import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.unit.dp
import dev.graft.app.ui.components.rememberTick
import dev.graft.app.ui.glass.DampedDragAnimation
import kotlin.math.roundToInt

/**
 * Bottom tabs with a liquid thumb: press to magnify it, drag left or right to change tab, and
 * release to snap with momentum (a quick flick reaches the next tab). Tapping works the same way.
 */
@Composable
internal fun LiquidTabBar(
    tabs: List<Pair<ImageVector, String>>,
    selectedIndex: Int,
    badges: List<Int>,
    onSelect: (Int) -> Unit,
) {
    val tick = rememberTick()
    val scope = rememberCoroutineScope()
    val count = tabs.size
    var tabWidth by remember { mutableFloatStateOf(1f) }
    val current by rememberUpdatedState(selectedIndex)
    val select by rememberUpdatedState(onSelect)
    val lastIndex = (count - 1).toFloat()
    val slop = LocalViewConfiguration.current.touchSlop
    // A tap and a drag both arrive as a gesture. Only a real drag may use fling momentum; otherwise
    // the thumb's own jump to the tapped tab was read as a fling and carried it to the far end.
    val gesture = remember { object { var downIndex = 0; var moved = 0f } }

    val damped = remember(count) {
        DampedDragAnimation(
            animationScope = scope,
            initialValue = selectedIndex.toFloat(),
            valueRange = 0f..lastIndex,
            visibilityThreshold = 0.001f,
            initialScale = 1f,
            pressedScale = 78f / 56f,
            onDragStarted = { pos ->
                gesture.downIndex = (pos.x / tabWidth).toInt().coerceIn(0, count - 1)
                gesture.moved = 0f
                updateValue(gesture.downIndex.toFloat())
            },
            onDragStopped = {
                val target = if (gesture.moved < slop) {
                    gesture.downIndex
                } else {
                    val flick = (velocity * lastIndex.coerceAtLeast(1f) * 0.22f).coerceIn(-1f, 1f)
                    (targetValue + flick).roundToInt().coerceIn(0, count - 1)
                }
                if (target != current) { tick(); select(target) }
                updateValue(target.toFloat())
            },
            onDrag = { _, drag ->
                gesture.moved += kotlin.math.abs(drag.x)
                updateValue((targetValue + drag.x / tabWidth).coerceIn(0f, lastIndex))
            },
        )
    }
    // Keeps the thumb in step when the route changes from somewhere else (back button, links).
    LaunchedEffect(selectedIndex) { damped.updateValue(selectedIndex.toFloat()) }
    val shown by remember(damped) { derivedStateOf { damped.value.roundToInt() } }
    val edge = MaterialTheme.colorScheme.onSurface
    val inset = with(LocalDensity.current) { 4.dp.toPx() }

    Box(
        Modifier
            .capsule()
            .height(64.dp)
            .background(
                Brush.verticalGradient(
                    listOf(
                        MaterialTheme.colorScheme.surfaceBright.copy(alpha = 0.92f),
                        MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.97f),
                    ),
                ),
            )
            .then(damped.modifier)
            .onSizeChanged { tabWidth = it.width.toFloat() / count },
    ) {
        // The thumb: slides with the finger, swells while pressed, lit by a thin rim.
        Box(
            Modifier
                .width(with(LocalDensity.current) { (tabWidth - 2 * inset).coerceAtLeast(0f).toDp() })
                .fillMaxHeight()
                .padding(vertical = 6.dp)
                .graphicsLayer {
                    translationX = inset + damped.value * tabWidth
                    scaleX = damped.scaleX
                    scaleY = damped.scaleY
                }
                .background(edge.copy(alpha = 0.10f), CircleShape)
                .border(1.dp, edge.copy(alpha = 0.22f), CircleShape),
        )
        Row(Modifier.fillMaxSize()) {
            tabs.forEachIndexed { i, (icon, label) ->
                val tint = if (shown == i) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                Column(
                    Modifier.weight(1f).fillMaxHeight().semantics(mergeDescendants = true) {
                        // The touch handling is custom, so screen readers need these to select a tab.
                        role = Role.Tab
                        this.selected = shown == i
                        onClick(label = "Open $label") { if (i != current) { tick(); select(i) }; true }
                    },
                    Arrangement.Center, Alignment.CenterHorizontally,
                ) {
                    BadgedBox(badge = {
                        val n = badges.getOrElse(i) { 0 }
                        if (n > 0) Badge { Text(if (n > 99) "99+" else n.toString()) }
                    }) { Icon(icon, null, tint = tint) }
                    Text(label, style = MaterialTheme.typography.labelSmall, color = tint)
                }
            }
        }
    }
}
