package com.dotmelo.music.music

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.util.AttributeSet
import android.view.View
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Full-bleed off-center Turntable Vinyl Disc + Specular Grooves + Articulated Silver Tonearm.
 * Smoothly rotates the vinyl platter and lowers the tonearm onto the grooves during playback.
 */
class VinylTurntableStageView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    var isPlayingActive: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                if (isAttachedToWindow) postInvalidateOnAnimation()
            }
        }

    var progressFraction: Float = 0f
        set(value) {
            val c = value.coerceIn(0f, 1f)
            if (field != c) {
                field = c
                invalidate()
            }
        }

    var accentColor: Int = Color.parseColor("#D71921")
        set(value) {
            field = value
            invalidate()
        }

    var isLightTheme: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    var plinthSurfaceColor: Int = Color.parseColor("#111319")
        set(value) {
            field = value
            invalidate()
        }

    var plinthStrokeColor: Int = Color.parseColor("#44FFFFFF")
        set(value) {
            field = value
            invalidate()
        }

    private var labelBitmap: Bitmap? = null
    private var labelShader: BitmapShader? = null
    private val shaderMatrix = Matrix()

    private var discAngleDeg = 0f
    private var armEngageFrac = 0f // 0 = parked off record, 1 = needle riding groove
    private var lastFrameNs = 0L

    private val dp = resources.displayMetrics.density
    private val discPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val groovePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.0f * dp
    }
    private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val armShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = Color.parseColor("#66000000")
    }
    private val armPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val armFillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val armPath = Path()
    private val tempRect = RectF()

    fun setArtworkBitmap(bmp: Bitmap?) {
        labelBitmap = bmp
        labelShader = bmp?.let { BitmapShader(it, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val now = System.nanoTime()
        val dt = if (lastFrameNs == 0L) 0.016f else ((now - lastFrameNs) / 1_000_000_000f).coerceIn(0.004f, 0.05f)
        lastFrameNs = now

        val reduced = runCatching { MusicThemeManager.isReducedMotion(context) }.getOrDefault(false)
        if (isPlayingActive && !reduced) {
            discAngleDeg = (discAngleDeg + dt * 24f) % 360f
        }
        val targetEngage = if (isPlayingActive) 1f else 0f
        val armStep = (dt * 4.5f).coerceAtMost(1f)
        armEngageFrac += (targetEngage - armEngageFrac) * armStep

        // Keep turntable platter & tonearm neatly below top header + clear of right edge rail
        val cx = w * 0.34f
        val cy = maxOf(190f * dp, h * 0.33f)
        val outerR = minOf(w * 0.44f, h * 0.24f)
        val labelR = outerR * 0.43f

        canvas.save()
        canvas.rotate(discAngleDeg, cx, cy)

        // Outer vinyl platter drop shadow
        discPaint.shader = null
        discPaint.color = if (isLightTheme) Color.parseColor("#280F172A") else Color.parseColor("#66000000")
        canvas.drawCircle(cx + 5f * dp, cy + 9f * dp, outerR + 3f * dp, discPaint)

        // Satin charcoal vinyl platter body
        discPaint.color = if (isLightTheme) Color.parseColor("#1F242D") else Color.parseColor("#18191D")
        canvas.drawCircle(cx, cy, outerR, discPaint)

        // Rotating iridescent sweep reflections across grooves
        sheenPaint.shader = SweepGradient(
            cx,
            cy,
            intArrayOf(
                Color.parseColor("#08FFFFFF"),
                Color.parseColor("#32FFFFFF"),
                Color.parseColor("#08FFFFFF"),
                Color.parseColor("#28FFFFFF"),
                Color.parseColor("#08FFFFFF")
            ),
            floatArrayOf(0f, 0.18f, 0.45f, 0.72f, 1f)
        )
        canvas.drawCircle(cx, cy, outerR * 0.985f, sheenPaint)

        // Fine concentric vinyl record grooves
        val grooveCount = 24
        val startGroove = labelR * 1.10f
        val endGroove = outerR * 0.96f
        for (i in 0..grooveCount) {
            val f = i.toFloat() / grooveCount
            val r = startGroove + (endGroove - startGroove) * f
            groovePaint.color = if (i % 5 == 0) Color.parseColor("#34FFFFFF") else Color.parseColor("#18FFFFFF")
            groovePaint.strokeWidth = if (i % 5 == 0) 1.25f * dp else 0.75f * dp
            canvas.drawCircle(cx, cy, r, groovePaint)
        }

        // Outer rim lip
        ringPaint.strokeWidth = 2.2f * dp
        ringPaint.color = if (isLightTheme) Color.parseColor("#70FFFFFF") else Color.parseColor("#44FFFFFF")
        canvas.drawCircle(cx, cy, outerR - 1.5f * dp, ringPaint)

        // Rotating center album label
        val shader = labelShader
        val bmp = labelBitmap
        if (shader != null && bmp != null && !bmp.isRecycled) {
            val scale = maxOf((labelR * 2f) / bmp.width.coerceAtLeast(1), (labelR * 2f) / bmp.height.coerceAtLeast(1))
            shaderMatrix.reset()
            shaderMatrix.setScale(scale, scale)
            shaderMatrix.postTranslate(cx - (bmp.width * scale) / 2f, cy - (bmp.height * scale) / 2f)
            shader.setLocalMatrix(shaderMatrix)
            labelPaint.shader = shader
            canvas.drawCircle(cx, cy, labelR, labelPaint)
        } else {
            labelPaint.shader = null
            labelPaint.color = accentColor
            canvas.drawCircle(cx, cy, labelR, labelPaint)
        }

        // Label border + chrome center spindle
        ringPaint.strokeWidth = 2f * dp
        ringPaint.color = Color.parseColor("#66FFFFFF")
        canvas.drawCircle(cx, cy, labelR, ringPaint)

        discPaint.color = Color.parseColor("#23262E")
        canvas.drawCircle(cx, cy, 9.5f * dp, discPaint)
        discPaint.color = Color.parseColor("#E5E7EB")
        canvas.drawCircle(cx, cy, 4.5f * dp, discPaint)
        canvas.restore()

        // Articulated metallic Tonearm anchored top-right
        drawTonearm(canvas, w, cx, cy, outerR, labelR)

        val settling = kotlin.math.abs(targetEngage - armEngageFrac) > 0.01f
        if ((isPlayingActive && !reduced) || settling) {
            if (isAttachedToWindow) postInvalidateOnAnimation()
        } else {
            lastFrameNs = 0L
        }
    }

    private fun drawTonearm(canvas: Canvas, w: Float, discCx: Float, discCy: Float, outerR: Float, labelR: Float) {
        val pivotX = w - 42f * dp
        val pivotY = maxOf(134f * dp, discCy - outerR * 0.68f)

        // Base plinth adapts to Light & Dark theme
        armFillPaint.color = if (isLightTheme) plinthSurfaceColor else Color.parseColor("#141720")
        tempRect.set(pivotX - 22f * dp, pivotY - 20f * dp, pivotX + 22f * dp, pivotY + 36f * dp)
        canvas.drawRoundRect(tempRect, 18f * dp, 18f * dp, armFillPaint)
        ringPaint.strokeWidth = 1.2f * dp
        ringPaint.color = if (isLightTheme) plinthStrokeColor else Color.parseColor("#44FFFFFF")
        canvas.drawRoundRect(tempRect, 18f * dp, 18f * dp, ringPaint)

        // Gimbal disc
        armFillPaint.color = if (isLightTheme) Color.parseColor("#94A3B8") else Color.parseColor("#CBD5E1")
        canvas.drawCircle(pivotX, pivotY, 16f * dp, armFillPaint)
        armFillPaint.color = if (isLightTheme) Color.parseColor("#334155") else Color.parseColor("#1E293B")
        canvas.drawCircle(pivotX, pivotY, 8f * dp, armFillPaint)

        // Sweep tonearm angle across groove (parked outside platter -> active tracking radius)
        val grooveSpanR = labelR + (outerR - labelR) * (0.78f - progressFraction * 0.56f)
        val activeTargetX = discCx + grooveSpanR * 0.62f
        val activeTargetY = discCy + grooveSpanR * 0.54f
        val parkedTargetX = pivotX - 18f * dp
        val parkedTargetY = pivotY + outerR * 0.92f

        val needleX = parkedTargetX + (activeTargetX - parkedTargetX) * armEngageFrac
        val needleY = parkedTargetY + (activeTargetY - parkedTargetY) * armEngageFrac

        val elbowX = pivotX + (needleX - pivotX) * 0.68f + 16f * dp * armEngageFrac
        val elbowY = pivotY + (needleY - pivotY) * 0.72f

        armPath.reset()
        armPath.moveTo(pivotX + 8f * dp, pivotY - 18f * dp)
        armPath.lineTo(pivotX, pivotY)
        armPath.lineTo(elbowX, elbowY)
        armPath.lineTo(needleX, needleY)

        // Arm shadow
        armShadowPaint.strokeWidth = 8.0f * dp
        armShadowPaint.color = if (isLightTheme) Color.parseColor("#2A0F172A") else Color.parseColor("#66000000")
        canvas.save()
        canvas.translate(-3.5f * dp, 5.5f * dp)
        canvas.drawPath(armPath, armShadowPaint)
        canvas.restore()

        // Brushed aluminum tube
        armPaint.strokeWidth = 6.0f * dp
        armPaint.color = if (isLightTheme) Color.parseColor("#64748B") else Color.parseColor("#CBD5E1")
        canvas.drawPath(armPath, armPaint)
        armPaint.strokeWidth = 2.2f * dp
        armPaint.color = if (isLightTheme) Color.parseColor("#F1F5F9") else Color.WHITE
        canvas.drawPath(armPath, armPaint)

        // Counterweight block top-right
        armFillPaint.color = if (isLightTheme) Color.parseColor("#64748B") else Color.parseColor("#94A3B8")
        canvas.save()
        val tailAngle = Math.toDegrees(kotlin.math.atan2((elbowY - pivotY).toDouble(), (elbowX - pivotX).toDouble())).toFloat()
        canvas.rotate(tailAngle - 90f, pivotX, pivotY)
        tempRect.set(pivotX - 8.5f * dp, pivotY - 28f * dp, pivotX + 8.5f * dp, pivotY - 12f * dp)
        canvas.drawRoundRect(tempRect, 4f * dp, 4f * dp, armFillPaint)
        canvas.restore()

        // Accent-tipped cartridge headshell at stylus tip
        val dx = needleX - elbowX
        val dy = needleY - elbowY
        val headAngle = Math.toDegrees(kotlin.math.atan2(dy.toDouble(), dx.toDouble())).toFloat()
        canvas.save()
        canvas.translate(needleX, needleY)
        canvas.rotate(headAngle - 90f)
        armFillPaint.color = Color.parseColor("#0B0D12")
        tempRect.set(-6.0f * dp, -13f * dp, 6.0f * dp, 10f * dp)
        canvas.drawRoundRect(tempRect, 4f * dp, 4f * dp, armFillPaint)
        armFillPaint.color = accentColor
        canvas.drawCircle(-2.2f * dp, -2f * dp, 1.3f * dp, armFillPaint)
        canvas.drawCircle(2.2f * dp, -2f * dp, 1.3f * dp, armFillPaint)
        // Finger lift hook
        armPaint.strokeWidth = 1.5f * dp
        armPaint.color = Color.WHITE
        canvas.drawLine(-5.0f * dp, 5.5f * dp, -11f * dp, 9.5f * dp, armPaint)
        canvas.restore()
    }
}
