package dev.lunyx.veilguard.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntSize
import kotlin.math.hypot
import kotlin.math.min

/** 3x3 gesture pad. Reports point indexes 0..8; never stores the pattern. */
@Composable
fun PatternPad(
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    resetKey: Any? = null,
    onComplete: (List<Int>) -> Unit
) {
    var points by remember { mutableStateOf(emptyList<Int>()) }
    var finger by remember { mutableStateOf<Offset?>(null) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    LaunchedEffect(resetKey) {
        points = emptyList()
        finger = null
    }
    val active = MaterialTheme.colorScheme.primary
    val idle = MaterialTheme.colorScheme.outline
    val inner = MaterialTheme.colorScheme.onPrimary
    val spec = MaterialTheme.motionScheme.fastSpatialSpec<Float>()
    val grow = (0..8).map { i -> animateFloatAsState(if (i in points) 1f else 0f, spec, label = "node$i") }

    Canvas(
        modifier
            .aspectRatio(1f)
            .onSizeChanged { size = it }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                val hitRadius = 28.dp.toPx()
                fun addNearest(position: Offset) {
                    val hit = patternCenters(size).withIndex()
                        .map { it.index to hypot(it.value.x - position.x, it.value.y - position.y) }
                        .filter { it.second <= hitRadius }
                        .minByOrNull { it.second }?.first ?: return
                    if (hit !in points) points = points + hit
                }
                detectDragGestures(
                    onDragStart = { start ->
                        points = emptyList()
                        finger = start
                        addNearest(start)
                    },
                    onDrag = { change, _ ->
                        change.consume()
                        finger = change.position
                        addNearest(change.position)
                    },
                    onDragEnd = {
                        finger = null
                        onComplete(points)
                    },
                    onDragCancel = { finger = null }
                )
            }
    ) {
        val centers = patternCenters(IntSize(this.size.width.toInt(), this.size.height.toInt()))
        if (points.isNotEmpty()) {
            val path = Path()
            points.forEachIndexed { index, point ->
                val c = centers[point]
                if (index == 0) path.moveTo(c.x, c.y) else path.lineTo(c.x, c.y)
            }
            finger?.let { path.lineTo(it.x, it.y) }
            drawPath(path, active, style = Stroke(width = 6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        centers.forEachIndexed { index, c ->
            val t = grow[index].value.coerceAtLeast(0f)
            if (t > 0f) drawCircle(active.copy(alpha = 0.16f * t.coerceAtMost(1f)), radius = 30.dp.toPx() * t, center = c)
            drawCircle(if (t > 0.5f) active else idle, radius = (7 + 6 * t).dp.toPx(), center = c)
            if (t > 0f) drawCircle(inner, radius = (4f * t).dp.toPx(), center = c)
        }
    }
}

private fun patternCenters(size: IntSize): List<Offset> {
    val side = min(size.width, size.height).toFloat()
    val startX = (size.width - side) / 2f
    val startY = (size.height - side) / 2f
    val padding = side * 0.18f
    val step = (side - padding * 2f) / 2f
    return (0..8).map { i -> Offset(startX + padding + (i % 3) * step, startY + padding + (i / 3) * step) }
}
