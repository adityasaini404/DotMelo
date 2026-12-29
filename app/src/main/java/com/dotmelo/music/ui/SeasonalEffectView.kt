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
    private var running: Boolean = false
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
            stopAnim()
            particles.clear()
            visibility = GONE
            invalidate()
            return
        }
        visibility = VISIBLE
        if (changed && widthF > 10f && heightF > 10f) {
            seedParticles()
        }
        startAnim()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        widthF = w.toFloat()
        heightF = h.toFloat()
        if (effectId != "off" && widthF > 10f && heightF > 10f) {
            seedParticles()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (effectId != "off" && !MusicThemeManager.isReducedMotion(context)) {
            startAnim()
        }
    }

    override fun onDetachedFromWindow() {
        stopAnim()
        super.onDetachedFromWindow()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == VISIBLE && effectId != "off" && !MusicThemeManager.isReducedMotion(context)) {
            startAnim()
        } else {
            stopAnim()
        }
    }

    private fun startAnim() {
        if (running || !isAttachedToWindow) return
        running = true
        lastFrameNs = 0L
        Choreographer.getInstance().postFrameCallback(this)
    }

    private fun stopAnim() {
        if (!running) return
        running = false
        Choreographer.getInstance().removeFrameCallback(this)
    }

    private fun seedParticles() {
        particles.clear()
        val dp = resources.displayMetrics.density
        val count = when (effectId) {
            "rain" -> 42
            "snow" -> 36
            "bubbles" -> 20
            "autumn" -> 18
            "petals" -> 22
            "fireflies" -> 24
            else -> 0
        }
        val autumnColors = intArrayOf(
            Color.parseColor("#E05A2B"),
            Color.parseColor("#F59E0B"),
            Color.parseColor("#B45309"),
            Color.parseColor("#DC2626")
        )
        val petalColors = intArrayOf(
            Color.parseColor("#F9A8D4"),
            Color.parseColor("#F472B6"),
            Color.parseColor("#FCE7F3")
        )
        val bubbleColors = if (isLightBg) {
            intArrayOf(Color.parseColor("#3B82F6"), Color.parseColor("#8B5CF6"), Color.parseColor("#D71921"))
        } else {
            intArrayOf(Color.parseColor("#FFFFFF"), Color.parseColor("#93C5FD"), Color.parseColor("#F9A8D4"))
        }
        for (i in 0 until count) {
            val x = Random.nextFloat() * widthF
            val y = Random.nextFloat() * heightF
            when (effectId) {
                "snow" -> particles.add(
                    Particle(
                        x, y,
                        vx = Random.nextFloat() * 16f - 8f,
                        vy = (22f + Random.nextFloat() * 34f) * dp,
                        size = (2.1f + Random.nextFloat() * 3.4f) * dp,
                        alpha = 0.28f + Random.nextFloat() * 0.52f,
                        phase = Random.nextFloat() * (2f * PI.toFloat()),
                        rot = 0f, vrot = 0f,
                        color = if (isLightBg) Color.parseColor("#64748B") else Color.WHITE
                    )
                )
                "bubbles" -> particles.add(
                    Particle(
                        x, y,
                        vx = Random.nextFloat() * 10f - 5f,
                        vy = -(18f + Random.nextFloat() * 28f) * dp,
                        size = (6f + Random.nextFloat() * 14f) * dp,
                        alpha = 0.14f + Random.nextFloat() * 0.22f,
                        phase = Random.nextFloat() * (2f * PI.toFloat()),
                        rot = 0f, vrot = 0f,
                        color = bubbleColors[i % bubbleColors.size]
                    )
                )
                "autumn" -> particles.add(
                    Particle(
                        x, y,
                        vx = (12f + Random.nextFloat() * 20f) * dp,
                        vy = (26f + Random.nextFloat() * 28f) * dp,
                        size = (5f + Random.nextFloat() * 5f) * dp,
                        alpha = 0.35f + Random.nextFloat() * 0.42f,
                        phase = Random.nextFloat() * (2f * PI.toFloat()),
                        rot = Random.nextFloat() * 360f,
                        vrot = (Random.nextFloat() * 60f - 30f),
                        color = autumnColors[i % autumnColors.size]
                    )
                )
                "petals" -> particles.add(
                    Particle(
                        x, y,
                        vx = (10f + Random.nextFloat() * 14f) * dp,
                        vy = (20f + Random.nextFloat() * 24f) * dp,
                        size = (4.2f + Random.nextFloat() * 3.8f) * dp,
                        alpha = 0.38f + Random.nextFloat() * 0.38f,
                        phase = Random.nextFloat() * (2f * PI.toFloat()),
                        rot = Random.nextFloat() * 360f,
                        vrot = (Random.nextFloat() * 80f - 40f),
                        color = petalColors[i % petalColors.size]
                    )
                )
                "rain" -> particles.add(
                    Particle(
                        x, y,
                        vx = -48f * dp,
                        vy = (320f + Random.nextFloat() * 210f) * dp,
                        size = (11f + Random.nextFloat() * 12f) * dp,
                        alpha = 0.16f + Random.nextFloat() * 0.22f,
                        phase = 0f, rot = 0f, vrot = 0f,
                        color = if (isLightBg) Color.parseColor("#334155") else Color.parseColor("#CBD5E1")
                    )
                )
                "fireflies" -> particles.add(
                    Particle(
                        x, y,
                        vx = (Random.nextFloat() * 16f - 8f) * dp,
                        vy = (Random.nextFloat() * 14f - 7f) * dp,
                        size = (2.2f + Random.nextFloat() * 2.6f) * dp,
                        alpha = 0.25f + Random.nextFloat() * 0.65f,
                        phase = Random.nextFloat() * (2f * PI.toFloat()),
                        rot = 0f, vrot = 0f,
                        color = if (i % 3 == 0) Color.parseColor("#D71921") else Color.parseColor("#FDE047")
                    )
                )
            }
        }
    }

    override fun doFrame(frameTimeNanos: Long) {
        if (!running || widthF <= 10f || heightF <= 10f) return
        val dt = if (lastFrameNs == 0L) 0.016f else ((frameTimeNanos - lastFrameNs) / 1_000_000_000f).coerceIn(0.004f, 0.05f)
        lastFrameNs = frameTimeNanos

        for (p in particles) {
            p.phase += dt * 1.9f
            when (effectId) {
                "snow" -> {
                    p.x += (p.vx + sin(p.phase) * 14f) * dt
                    p.y += p.vy * dt
                    if (p.y > heightF + 20f) { p.y = -15f; p.x = Random.nextFloat() * widthF }
                    if (p.x > widthF + 20f) p.x = -10f else if (p.x < -20f) p.x = widthF + 10f
                }
                "bubbles" -> {
                    p.x += sin(p.phase) * 18f * dt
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
                    p.x += (p.vx + cos(p.phase) * 10f) * dt
                    p.y += (p.vy + sin(p.phase * 1.3f) * 10f) * dt
                    if (p.x < 0f) p.x = widthF else if (p.x > widthF) p.x = 0f
                    if (p.y < 0f) p.y = heightF else if (p.y > heightF) p.y = 0f
                }
            }
        }
        invalidate()
        Choreographer.getInstance().postFrameCallback(this)
    }

    override fun onDraw(canvas: Canvas) {
        if (effectId == "off" || particles.isEmpty()) return
        val dp = resources.displayMetrics.density
        for (p in particles) {
            when (effectId) {
                "snow" -> {
                    paint.color = p.color
                    paint.alpha = (p.alpha * 255).toInt().coerceIn(20, 220)
                    canvas.drawCircle(p.x, p.y, p.size, paint)
                }
                "bubbles" -> {
                    paint.color = p.color
                    paint.alpha = (p.alpha * 95).toInt().coerceIn(10, 60)
                    canvas.drawCircle(p.x, p.y, p.size, paint)
                    strokePaint.color = p.color
                    strokePaint.strokeWidth = 1.2f * dp
                    strokePaint.alpha = (p.alpha * 240).toInt().coerceIn(24, 150)
                    canvas.drawCircle(p.x, p.y, p.size, strokePaint)
                    paint.color = Color.WHITE
                    paint.alpha = (p.alpha * 210).toInt().coerceIn(20, 120)
                    canvas.drawCircle(p.x - p.size * 0.32f, p.y - p.size * 0.32f, p.size * 0.2f, paint)
                }
                "autumn", "petals" -> {
                    canvas.save()
                    canvas.translate(p.x, p.y)
                    canvas.rotate(p.rot)
                    path.reset()
                    path.moveTo(0f, -p.size)
                    path.quadTo(p.size * 0.85f, 0f, 0f, p.size)
                    path.quadTo(-p.size * 0.85f, 0f, 0f, -p.size)
                    path.close()
                    paint.color = p.color
                    paint.alpha = (p.alpha * 235).toInt().coerceIn(30, 200)
                    canvas.drawPath(path, paint)
                    canvas.restore()
                }
                "rain" -> {
                    strokePaint.color = p.color
                    strokePaint.strokeWidth = 1.35f * dp
                    strokePaint.alpha = (p.alpha * 255).toInt().coerceIn(20, 120)
                    canvas.drawLine(p.x, p.y, p.x - p.size * 0.22f, p.y + p.size, strokePaint)
                }
                "fireflies" -> {
                    val twinkle = (0.35f + 0.65f * ((sin(p.phase * 2.1f) + 1f) * 0.5f))
                    paint.color = p.color
                    paint.alpha = (p.alpha * twinkle * 75).toInt().coerceIn(10, 80)
                    canvas.drawCircle(p.x, p.y, p.size * 2.7f, paint)
                    paint.alpha = (p.alpha * twinkle * 240).toInt().coerceIn(30, 240)
                    canvas.drawCircle(p.x, p.y, p.size, paint)
                }
            }
        }
    }
}
