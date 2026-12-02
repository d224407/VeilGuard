package dev.lunyx.veilguard

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.hypot

/** Small 3x3 gesture credential view. It never stores raw patterns. */
class PatternView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {
    private val pointPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(4f)
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val points = mutableListOf<Int>()
    private var activeX = Float.NaN
    private var activeY = Float.NaN
    var onPatternComplete: ((List<Int>) -> Unit)? = null
    var onPatternChanged: ((List<Int>) -> Unit)? = null

    init { isClickable = true }

    fun clearPattern() {
        points.clear()
        activeX = Float.NaN
        activeY = Float.NaN
        invalidate()
        onPatternChanged?.invoke(emptyList())
    }

    fun pattern(): List<Int> = points.toList()

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val centers = centers()
        if (points.isNotEmpty()) {
            val path = Path()
            points.forEachIndexed { index, point ->
                val (x, y) = centers[point]
                if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            if (activeX.isFinite() && activeY.isFinite()) path.lineTo(activeX, activeY)
            linePaint.color = 0xFF5965D8.toInt()
            canvas.drawPath(path, linePaint)
        }
        centers.forEachIndexed { index, (x, y) ->
            pointPaint.style = Paint.Style.FILL
            pointPaint.color = if (points.contains(index)) 0xFF5965D8.toInt() else 0xFFD5D9E5.toInt()
            canvas.drawCircle(x, y, dp(9f), pointPaint)
            if (points.contains(index)) {
                pointPaint.color = 0xFFFFFFFF.toInt()
                canvas.drawCircle(x, y, dp(3.5f), pointPaint)
            }
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                clearPattern()
                activeX = event.x
                activeY = event.y
                addNearest(event.x, event.y)
                parent?.requestDisallowInterceptTouchEvent(true)
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                activeX = event.x
                activeY = event.y
                addNearest(event.x, event.y)
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP -> {
                activeX = Float.NaN
                activeY = Float.NaN
                invalidate()
                val completed = points.toList()
                onPatternComplete?.invoke(completed)
                parent?.requestDisallowInterceptTouchEvent(false)
                performClick()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                activeX = Float.NaN
                activeY = Float.NaN
                parent?.requestDisallowInterceptTouchEvent(false)
                invalidate()
                return true
            }
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    private fun addNearest(x: Float, y: Float) {
        val radius = dp(24f)
        val nearest = centers().mapIndexed { index, pair ->
            index to hypot(pair.first - x, pair.second - y)
        }.filter { it.second <= radius }.minByOrNull { it.second }?.first ?: return
        if (!points.contains(nearest)) {
            points += nearest
            onPatternChanged?.invoke(points.toList())
        }
    }

    private fun centers(): List<Pair<Float, Float>> {
        val side = minOf(width, height).toFloat()
        val startX = (width - side) / 2f
        val startY = (height - side) / 2f
        val padding = side * 0.18f
        val step = (side - padding * 2f) / 2f
        return (0..8).map { i ->
            startX + padding + (i % 3) * step to startY + padding + (i / 3) * step
        }
    }

    private fun dp(value: Float): Float = value * resources.displayMetrics.density
}
