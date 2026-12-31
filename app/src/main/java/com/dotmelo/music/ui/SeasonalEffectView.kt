package com.dotmelo.music.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.Choreographer
import android.view.View
import com.dotmelo.music.music.MusicThemeManager
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * Lightweight, touch-transparent Canvas ambient overlay for seasonal & mood animations:
 * off | snow | bubbles | autumn | rain | fireflies | petals
 */
class SeasonalEffectView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr), Choreographer.FrameCallback {

    private data class Particle(
        var x: Float,
        var y: Float,
        var vx: Float,
        var vy: Float,
        var size: Float,
        var alpha: Float,
        var phase: Float,
        var rot: Float,
        var vrot: Float,
        var color: Int
    )

    private var effectId: String = "off"
    private val particles = mutableListOf<Particle>()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val path = Path()
    private var lastFrameNs: Long = 0L
    private var wantAnim: Boolean = false
    private var frameScheduled: Boolean = false
    private var widthF: Float = 0f
    private var heightF: Float = 0f
    private var isLightBg: Boolean = false

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun setEffect(id: String, lightBg: Boolean) {
        val clean = id.lowercase().trim()
        val changed = clean != effectId || lightBg != isLightBg
        effectId = clean
        isLightBg = lightBg
        if (clean == "off" || MusicThemeManager.isReducedMotion(context)) {
            wantAnim = false
            stopAnim()
            particles.clear()
            visibility = GONE
            invalidate()
            return
        }
        wantAnim = true
        visibility = VISIBLE
        if (changed) {
            particles.clear()
            if (widthF > 10f && heightF > 10f) {
                seedParticles()
            } else {
                requestLayout()
            }
        }
        startAnim()
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        widthF = w.toFloat()
        heightF = h.toFloat()
        if (effectId != "off" && widthF > 10f && heightF > 10f) {
            seedParticles()
            if (wantAnim) startAnim()
        }
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        val w = (right - left).toFloat()
        val h = (bottom - top).toFloat()
        if (w > 10f && h > 10f) {
            widthF = w
            heightF = h
            if (wantAnim && effectId != "off" && particles.isEmpty()) {
                seedParticles()
                startAnim()
            }
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (wantAnim && effectId != "off" && !MusicThemeManager.isReducedMotion(context)) {
            startAnim()
        }
    }

    override fun onDetachedFromWindow() {
        stopAnim()
        super.onDetachedFromWindow()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == VISIBLE && wantAnim && effectId != "off" && !MusicThemeManager.isReducedMotion(context)) {
            startAnim()
        } else {
            stopAnim()
        }
    }

    private fun startAnim() {
        if (!wantAnim || frameScheduled || !isAttachedToWindow) return
        frameScheduled = true
        lastFrameNs = 0L
        Choreographer.getInstance().postFrameCallback(this)
    }

    private fun stopAnim() {
        if (!frameScheduled) return
        frameScheduled = false
        Choreographer.getInstance().removeFrameCallback(this)
    }

    private fun seedParticles() {
        particles.clear()
        val dp = resources.displayMetrics.density
        val count = when (effectId) {
            "rain" -> 48
            "snow" -> 40
            "bubbles" -> 22
            "autumn" -> 20
            "petals" -> 24
            "fireflies" -> 26
            else -> 0
        }
        val autumnColors = intArrayOf(
            Color.parseColor("#EA580C"),
            Color.parseColor("#F59E0B"),
            Color.parseColor("#B45309"),
            Color.parseColor("#DC2626")
        )
        val petalColors = intArrayOf(
            Color.parseColor("#F9A8D4"),
            Color.parseColor("#F472B6"),
            Color.parseColor("#FBCFE8")
        )
        val bubbleColors = if (isLightBg) {
            intArrayOf(Color.parseColor("#2563EB"), Color.parseColor("#7C3AED"), Color.parseColor("#D71921"))
        } else {
            intArrayOf(Color.parseColor("#E0F2FE"), Color.parseColor("#93C5FD"), Color.parseColor("#F9A8D4"))
        }
        for (i in 0 until count) {
            val x = Random.nextFloat() * widthF
            val y = Random.nextFloat() * heightF
            when (effectId) {
                "snow" -> particles.add(
                    Particle(
                        x, y,
                        vx = Random.nextFloat() * 18f - 9f,
                        vy = (26f + Random.nextFloat() * 42f) * dp,
                        size = (2.6f + Random.nextFloat() * 4.2f) * dp,
                        alpha = 0.45f + Random.nextFloat() * 0.48f,
                        phase = Random.nextFloat() * (2f * PI.toFloat()),
                        rot = 0f, vrot = 0f,
                        color = if (isLightBg) Color.parseColor("#3B82F6") else Color.WHITE
                    )
                )
                "bubbles" -> particles.add(
                    Particle(
                        x, y,
                        vx = Random.nextFloat() * 12f - 6f,
                        vy = -(22f + Random.nextFloat() * 32f) * dp,
                        size = (8f + Random.nextFloat() * 16f) * dp,
                        alpha = 0.34f + Random.nextFloat() * 0.34f,
                        phase = Random.nextFloat() * (2f * PI.toFloat()),
                        rot = 0f, vrot = 0f,
                        color = bubbleColors[i % bubbleColors.size]
                    )
                )
                "autumn" -> particles.add(
                    Particle(
                        x, y,
                        vx = (14f + Random.nextFloat() * 22f) * dp,
                        vy = (28f + Random.nextFloat() * 32f) * dp,
                        size = (6f + Random.nextFloat() * 5.5f) * dp,
                        alpha = 0.55f + Random.nextFloat() * 0.35f,
                        phase = Random.nextFloat() * (2f * PI.toFloat()),
                        rot = Random.nextFloat() * 360f,
                        vrot = (Random.nextFloat() * 75f - 37.5f),
                        color = autumnColors[i % autumnColors.size]
                    )
                )
                "petals" -> particles.add(
                    Particle(
                        x, y,
                        vx = (10f + Random.nextFloat() * 16f) * dp,
                        vy = (22f + Random.nextFloat() * 28f) * dp,
                        size = (5f + Random.nextFloat() * 4.5f) * dp,
                        alpha = 0.52f + Random.nextFloat() * 0.35f,
                        phase = Random.nextFloat() * (2f * PI.toFloat()),
                        rot = Random.nextFloat() * 360f,
                        vrot = (Random.nextFloat() * 85f - 42.5f),
                        color = petalColors[i % petalColors.size]
                    )
                )
                "rain" -> particles.add(
                    Particle(
                        x, y,
                        vx = -52f * dp,
                        vy = (350f + Random.nextFloat() * 220f) * dp,
                        size = (13f + Random.nextFloat() * 14f) * dp,
                        alpha = 0.32f + Random.nextFloat() * 0.32f,
                        phase = 0f, rot = 0f, vrot = 0f,
                        color = if (isLightBg) Color.parseColor("#475569") else Color.parseColor("#E2E8F0")
                    )
                )
                "fireflies" -> particles.add(
                    Particle(
                        x, y,
                        vx = (Random.nextFloat() * 14f - 7f) * dp,
                        vy = (Random.nextFloat() * 12f - 6f) * dp,
                        size = (2.2f + Random.nextFloat() * 2.4f) * dp,
                        alpha = if (isLightBg) 0.28f + Random.nextFloat() * 0.34f else 0.34f + Random.nextFloat() * 0.42f,
                        phase = Random.nextFloat() * (2f * PI.toFloat()),
                        rot = 0f, vrot = 0f,
                        color = if (isLightBg) {
                            when (i % 3) {
                                0 -> Color.parseColor("#D71921")
                                1 -> Color.parseColor("#2563EB")
                                else -> Color.parseColor("#D97706")
                            }
                        } else {
                            when (i % 3) {
                                0 -> Color.parseColor("#FF2E54")
                                1 -> Color.parseColor("#FDE047")
                                else -> Color.parseColor("#38BDF8")
                            }
                        }
                    )
                )
            }
        }
    }

    override fun doFrame(frameTimeNanos: Long) {
        frameScheduled = false
        if (!wantAnim || effectId == "off") return

        if (widthF <= 10f && width > 10) widthF = width.toFloat()
        if (heightF <= 10f && height > 10) heightF = height.toFloat()
        if (widthF > 10f && heightF > 10f && particles.isEmpty()) {
            seedParticles()
        }

        val dt = if (lastFrameNs == 0L) 0.016f else ((frameTimeNanos - lastFrameNs) / 1_000_000_000f).coerceIn(0.004f, 0.05f)
        lastFrameNs = frameTimeNanos

        if (widthF > 10f && heightF > 10f) {
            for (p in particles) {
                p.phase += dt * 1.9f
                when (effectId) {
                    "snow" -> {
                        p.x += (p.vx + sin(p.phase) * 16f) * dt
                        p.y += p.vy * dt
                        if (p.y > heightF + 20f) { p.y = -15f; p.x = Random.nextFloat() * widthF }
                        if (p.x > widthF + 20f) p.x = -10f else if (p.x < -20f) p.x = widthF + 10f
                    }
                    "bubbles" -> {
                        p.x += sin(p.phase) * 20f * dt
                        p.y += p.vy * dt
                        if (p.y < -p.size * 2f) { p.y = heightF + p.size * 2f; p.x = Random.nextFloat() * widthF }
                    }
                    "autumn", "petals" -> {
                        p.x += (p.vx + sin(p.phase) * 26f) * dt
                        p.y += p.vy * dt
                        p.rot += p.vrot * dt
                        if (p.y > heightF + 25f) { p.y = -20f; p.x = Random.nextFloat() * widthF }
                        if (p.x > widthF + 25f) p.x = -15f
                    }
                    "rain" -> {
                        p.x += p.vx * dt
                        p.y += p.vy * dt
                        if (p.y > heightF + 24f || p.x < -24f) {
                            p.y = -Random.nextFloat() * 60f
                            p.x = Random.nextFloat() * (widthF + 90f)
                        }
                    }
                    "fireflies" -> {
                        p.x += (p.vx + cos(p.phase) * 11f) * dt
                        p.y += (p.vy + sin(p.phase * 1.3f) * 11f) * dt
                        if (p.x < 0f) p.x = widthF else if (p.x > widthF) p.x = 0f
                        if (p.y < 0f) p.y = heightF else if (p.y > heightF) p.y = 0f
                    }
                }
            }
            invalidate()
        }

        if (wantAnim && isAttachedToWindow && windowVisibility == VISIBLE) {
            frameScheduled = true
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    override fun onDraw(canvas: Canvas) {
        if (effectId == "off" || particles.isEmpty()) return
        val dp = resources.displayMetrics.density
        for (p in particles) {
            when (effectId) {
                "snow" -> {
                    paint.color = p.color
                    paint.alpha = (p.alpha * 85).toInt().coerceIn(18, 85)
                    canvas.drawCircle(p.x, p.y, p.size * 1.8f, paint)
                    paint.alpha = (p.alpha * 255).toInt().coerceIn(60, 235)
                    canvas.drawCircle(p.x, p.y, p.size, paint)
                }
                "bubbles" -> {
                    paint.color = p.color
                    paint.alpha = (p.alpha * 115).toInt().coerceIn(22, 85)
                    canvas.drawCircle(p.x, p.y, p.size, paint)
                    strokePaint.color = p.color
                    strokePaint.strokeWidth = 1.4f * dp
                    strokePaint.alpha = (p.alpha * 255).toInt().coerceIn(55, 200)
                    canvas.drawCircle(p.x, p.y, p.size, strokePaint)
                    paint.color = Color.WHITE
                    paint.alpha = (p.alpha * 235).toInt().coerceIn(45, 195)
                    canvas.drawCircle(p.x - p.size * 0.34f, p.y - p.size * 0.34f, p.size * 0.22f, paint)
                }
                "autumn", "petals" -> {
                    canvas.save()
                    canvas.translate(p.x, p.y)
                    canvas.rotate(p.rot)
                    path.reset()
                    path.moveTo(0f, -p.size)
                    path.quadTo(p.size * 0.88f, 0f, 0f, p.size)
                    path.quadTo(-p.size * 0.88f, 0f, 0f, -p.size)
                    path.close()
                    paint.color = p.color
                    paint.alpha = (p.alpha * 245).toInt().coerceIn(60, 220)
                    canvas.drawPath(path, paint)
                    canvas.restore()
                }
                "rain" -> {
                    strokePaint.color = p.color
                    strokePaint.strokeWidth = 1.5f * dp
                    strokePaint.alpha = (p.alpha * 255).toInt().coerceIn(45, 175)
                    canvas.drawLine(p.x, p.y, p.x - p.size * 0.24f, p.y + p.size, strokePaint)
                }
                "fireflies" -> {
                    val twinkle = (0.35f + 0.65f * ((sin(p.phase * 2.1f) + 1f) * 0.5f))
                    paint.color = p.color
                    paint.alpha = (p.alpha * twinkle * 95).toInt().coerceIn(18, 95)
                    canvas.drawCircle(p.x, p.y, p.size * 3.0f, paint)
                    paint.alpha = (p.alpha * twinkle * 255).toInt().coerceIn(50, 250)
                    canvas.drawCircle(p.x, p.y, p.size, paint)
                }
            }
        }
    }
}
