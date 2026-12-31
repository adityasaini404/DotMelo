package com.dotmelo.music.music

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import androidx.core.graphics.ColorUtils

/**
 * Curved Diagonal/Sweeping Arc Dial SeekBar with precision tick ruler underneath
 * and live touch scrubbing along the parabolic progress curve.
 */
class CurvedArcDialSeekBar @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    var progress: Int = 0
        set(value) {
            val c = value.coerceIn(0, max)
            if (field != c && !isDragging) {
                field = c
                invalidate()
            }
        }

    var max: Int = 1000
        set(value) {
            field = value.coerceAtLeast(1)
            invalidate()
        }

    var elapsedText: String = "0:00"
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    var durationText: String = "0:00"
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    var rightSafePaddingDp: Float = 0f
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    var activeColor: Int = Color.WHITE
        set(value) {
            field = value
            invalidate()
        }

    var trackColor: Int = Color.parseColor("#44FFFFFF")
        set(value) {
            field = value
            invalidate()
        }

    var labelColor: Int = Color.WHITE
        set(value) {
            field = value
            invalidate()
        }

    var onSeekListener: ((progress: Int, fromUser: Boolean, isFinished: Boolean) -> Unit)? = null

    private var isDragging = false
    private var dragProgress = 0
    private val dp = resources.displayMetrics.density
    private val sp = resources.displayMetrics.scaledDensity

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val activePath = Path()
    private val fullPath = Path()
    private val pathMeasure = PathMeasure()
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 10.5f * sp
        isFakeBoldText = true
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = resolveSize((84 * dp).toInt(), heightMeasureSpec)
        setMeasuredDimension(w, h)
    }

    private fun buildCurve(w: Float, h: Float) {
        val sx = 4f * dp
        val sy = h * 0.64f
        val ex = (w - rightSafePaddingDp * dp).coerceAtLeast(w * 0.55f)
        val cx = ex * 0.56f
        val cy = h * 0.44f
        val ey = 12f * dp
        fullPath.reset()
        fullPath.moveTo(sx, sy)
        fullPath.quadTo(cx, cy, ex, ey)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        buildCurve(w, h)
        pathMeasure.setPath(fullPath, false)
        val totalLen = pathMeasure.length.coerceAtLeast(1f)
        val shown = if (isDragging) dragProgress else progress
        val frac = (shown.toFloat() / max.toFloat()).coerceIn(0f, 1f)

        // Outer soft arc halo
        trackPaint.color = trackColor
        trackPaint.strokeWidth = 4.5f * dp
        canvas.drawPath(fullPath, trackPaint)

        // Active glowing progress segment along the exact Bezier arc
        activePath.reset()
        pathMeasure.getSegment(0f, totalLen * frac, activePath, true)
        trackPaint.color = activeColor
        trackPaint.strokeWidth = if (isDragging) 6f * dp else 4.8f * dp
        canvas.drawPath(activePath, trackPaint)

        // Precision ruler ticks below the curved track
        val tickCount = 24
        val pos = FloatArray(2)
        val tan = FloatArray(2)
        for (i in 1 until tickCount) {
            val f = i.toFloat() / tickCount
            pathMeasure.getPosTan(totalLen * f, pos, tan)
            // Normal pointing downward below curve
            var nx = -tan[1]
            var ny = tan[0]
            if (ny < 0f) {
                nx = -nx
                ny = -ny
            }
            val startOff = 11f * dp
            val len = if (i % 4 == 0) 9.5f * dp else 6.0f * dp
            val isPassed = f <= frac
            tickPaint.strokeWidth = if (i % 4 == 0) 2.2f * dp else 1.5f * dp
            tickPaint.color = if (isPassed) {
                ColorUtils.setAlphaComponent(activeColor, 200)
            } else {
                ColorUtils.setAlphaComponent(trackColor, 130)
            }
            canvas.drawLine(
                pos[0] + nx * startOff,
                pos[1] + ny * startOff,
                pos[0] + nx * (startOff + len),
                pos[1] + ny * (startOff + len),
                tickPaint
            )
        }

        // Current thumb position along curve
        pathMeasure.getPosTan(totalLen * frac, pos, tan)
        fillPaint.color = ColorUtils.setAlphaComponent(activeColor, 72)
        canvas.drawCircle(pos[0], pos[1], if (isDragging) 13f * dp else 9.5f * dp, fillPaint)
        fillPaint.color = activeColor
        canvas.drawCircle(pos[0], pos[1], if (isDragging) 7.5f * dp else 5.5f * dp, fillPaint)

        // Endpoint elapsed / total timestamps hugging ends cleanly without overlapping rail
        val endX = (w - rightSafePaddingDp * dp).coerceAtLeast(w * 0.55f)
        textPaint.color = ColorUtils.setAlphaComponent(labelColor, 225)
        textPaint.textAlign = Paint.Align.LEFT
        canvas.drawText(elapsedText, 10f * dp, h * 0.64f + 17f * dp, textPaint)
        textPaint.textAlign = Paint.Align.RIGHT
        canvas.drawText(durationText, (endX - 4f * dp).coerceAtLeast(60f * dp), 27f * dp, textPaint)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val w = width.toFloat().coerceAtLeast(1f)
        val endX = (w - rightSafePaddingDp * dp).coerceAtLeast(w * 0.55f)
        val startX = 4f * dp
        val frac = ((event.x - startX) / (endX - startX).coerceAtLeast(1f)).coerceIn(0f, 1f)
        val computed = (frac * max).toInt().coerceIn(0, max)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                isDragging = true
                dragProgress = computed
                invalidate()
                onSeekListener?.invoke(dragProgress, true, false)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                dragProgress = computed
                invalidate()
                onSeekListener?.invoke(dragProgress, true, false)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                isDragging = false
                progress = computed
                invalidate()
                onSeekListener?.invoke(computed, true, true)
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
        }
        return super.onTouchEvent(event)
    }
}
