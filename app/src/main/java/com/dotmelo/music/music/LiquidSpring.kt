package com.dotmelo.music.music

import android.content.Context
import android.view.MotionEvent
import android.view.View
import android.view.Choreographer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure-Kotlin interruptible damped harmonic spring solver & motion physics toolkit
 * designed to replicate iOS 26 Liquid Glass fluid gestures cleanly without extra deps.
 */
object LiquidSpring {

    data class SpringSpec(
        val stiffness: Float,
        val dampingRatio: Float,
        val settleThreshold: Float = 0.002f
    )

    // Calibrated spring targets matching requested gesture timings
    val SPEC_PRESS = SpringSpec(stiffness = 620f, dampingRatio = 0.80f)       // ~130ms
    val SPEC_TOGGLE = SpringSpec(stiffness = 380f, dampingRatio = 0.76f)      // ~300ms
    val SPEC_MENU = SpringSpec(stiffness = 360f, dampingRatio = 0.80f)        // ~310ms
    val SPEC_SHEET = SpringSpec(stiffness = 280f, dampingRatio = 0.85f)       // ~390ms
    val SPEC_NAV_LENS = SpringSpec(stiffness = 250f, dampingRatio = 0.74f)    // ~450ms subtle bounce
    val SPEC_RUBBER_BAND = SpringSpec(stiffness = 270f, dampingRatio = 0.86f) // ~400ms smooth return

    /**
     * Exact analytical/semi-implicit spring step that preserves live position + velocity
     * whenever target changes mid-flight (zero abrupt resets on gesture reversal).
     */
    class SpringSolver(
        initialValue: Float = 0f,
        var spec: SpringSpec = SPEC_NAV_LENS
    ) {
        var value: Float = initialValue
            private set
        var velocity: Float = 0f
            private set
        var target: Float = initialValue
            private set

        fun setTarget(newTarget: Float) {
            target = newTarget
        }

        fun snapTo(exactValue: Float) {
            value = exactValue
            target = exactValue
            velocity = 0f
        }

        fun addVelocity(deltaV: Float) {
            velocity += deltaV
        }

        fun setValueAndVelocity(v: Float, vel: Float) {
            value = v
            velocity = vel
        }

        fun isSettled(): Boolean {
            val disp = abs(target - value)
            return disp <= spec.settleThreshold && abs(velocity) <= spec.settleThreshold * 8f
        }

        fun step(dtSec: Float): Boolean {
            val dt = dtSec.coerceIn(0.001f, 0.032f)
            val omega = sqrt(spec.stiffness.coerceAtLeast(10f))
            val zeta = spec.dampingRatio.coerceAtLeast(0.15f)
            val x0 = value - target
            val v0 = velocity

            if (abs(x0) <= spec.settleThreshold && abs(v0) <= spec.settleThreshold * 8f) {
                value = target
                velocity = 0f
                return false
            }

            if (zeta < 1f) {
                val omegaD = omega * sqrt(1f - zeta * zeta)
                val decay = exp(-zeta * omega * dt)
                val c1 = x0
                val c2 = (v0 + zeta * omega * x0) / omegaD
                val cosT = cos(omegaD * dt)
                val sinT = sin(omegaD * dt)
                val xNew = decay * (c1 * cosT + c2 * sinT)
                val vNew = decay * (
                    (-zeta * omega * c1 + omegaD * c2) * cosT +
                        (-zeta * omega * c2 - omegaD * c1) * sinT
                    )
                value = target + xNew
                velocity = vNew
            } else {
                // Critically / over-damped exact step
                val decay = exp(-omega * dt)
                val c1 = x0
                val c2 = v0 + omega * x0
                val xNew = (c1 + c2 * dt) * decay
                val vNew = (c2 - omega * (c1 + c2 * dt)) * decay
                value = target + xNew
                velocity = vNew
            }
            if (isSettled()) {
                value = target
                velocity = 0f
                return false
            }
            return true
        }
    }

    /**
     * Converts raw horizontal drag velocity (px/s) into natural stretch factor capped at 30% (1.30f).
     */
    fun computeVelocityStretch(velocityPxPerSec: Float, referenceScalePx: Float = 1600f): Float {
        val norm = abs(velocityPxPerSec) / referenceScalePx.coerceAtLeast(100f)
        val eased = (1f - exp(-norm * 1.15f)).coerceIn(0f, 1f)
        return 1f + eased * 0.30f
    }

    /**
     * Computes elastic rubber-band displacement: ~0.5x near boundary with asymptotic resistance.
     */
    fun computeRubberBandOffset(rawOverscrollPx: Float, dimensionPx: Float): Float {
        val dim = dimensionPx.coerceAtLeast(120f)
        val absPull = abs(rawOverscrollPx)
        val resistance = (1f - 1f / (1f + absPull / (dim * 0.52f))) * dim * 0.26f
        return if (rawOverscrollPx >= 0f) resistance else -resistance
    }

    /**
     * Attaches an interruptible spring press + dynamic specular spotlight listener to any View.
     */
    fun attachGlassTouchPhysics(
        view: View,
        glassDrawable: LiquidGlassDrawable? = null,
        pressScale: Float = 0.962f,
        drawableProvider: (() -> LiquidGlassDrawable?)? = null,
        onTap: ((View) -> Unit)? = null
    ) {
        val solver = SpringSolver(1f, SPEC_PRESS)
        var running = false
        var lastNs = 0L
        var movedOut = false

        fun activeDrawable(): LiquidGlassDrawable? =
            drawableProvider?.invoke() ?: glassDrawable ?: (view.background as? LiquidGlassDrawable)

        val frameCb = object : Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                val dt = if (lastNs == 0L) 0.016f else (frameTimeNanos - lastNs) / 1_000_000_000f
                lastNs = frameTimeNanos
                val alive = solver.step(dt)
                view.scaleX = solver.value
                view.scaleY = solver.value
                activeDrawable()?.setPressProgress(((1f - solver.value) / (1f - pressScale).coerceAtLeast(0.01f)).coerceIn(0f, 1.2f))
                if (alive && view.isAttachedToWindow) {
                    Choreographer.getInstance().postFrameCallback(this)
                } else {
                    running = false
                    lastNs = 0L
                }
            }
        }

        fun driveTo(targetScale: Float) {
            if (isReducedMotion(view.context)) {
                solver.snapTo(targetScale)
                view.scaleX = targetScale
                view.scaleY = targetScale
                return
            }
            solver.setTarget(targetScale)
            if (!running) {
                running = true
                lastNs = 0L
                Choreographer.getInstance().postFrameCallback(frameCb)
            }
        }

        view.setOnTouchListener { v, ev ->
            val w = v.width.coerceAtLeast(1).toFloat()
            val h = v.height.coerceAtLeast(1).toFloat()
            val gd = activeDrawable()
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    movedOut = false
                    gd?.setSpecularFocus((ev.x / w).coerceIn(0f, 1f), (ev.y / h).coerceIn(0f, 1f), true)
                    driveTo(pressScale)
                    onTap != null || (!v.isClickable && !v.isLongClickable)
                }
                MotionEvent.ACTION_MOVE -> {
                    val inside = ev.x >= -24f && ev.y >= -24f && ev.x <= w + 24f && ev.y <= h + 24f
                    gd?.setSpecularFocus((ev.x / w).coerceIn(0f, 1f), (ev.y / h).coerceIn(0f, 1f), inside)
                    if (!inside && !movedOut) {
                        movedOut = true
                        driveTo(1f)
                    } else if (inside && movedOut) {
                        movedOut = false
                        driveTo(pressScale)
                    }
                    onTap != null || (!v.isClickable && !v.isLongClickable)
                }
                MotionEvent.ACTION_UP -> {
                    gd?.setSpecularFocus(0.22f, 0.18f, false)
                    driveTo(1f)
                    if (!movedOut && onTap != null) {
                        v.performClick()
                        onTap.invoke(v)
                        true
                    } else {
                        false
                    }
                }
                MotionEvent.ACTION_CANCEL -> {
                    gd?.setSpecularFocus(0.22f, 0.18f, false)
                    driveTo(1f)
                    false
                }
                else -> false
            }
        }
    }

    /**
     * One-shot interruptible Choreographer spring driver for translations, scales, or progress floats.
     */
    class FloatSpringDriver(
        private val context: Context,
        initial: Float,
        spec: SpringSpec,
        private val onUpdate: (value: Float, velocity: Float) -> Unit
    ) {
        val solver = SpringSolver(initial, spec)
        private var scheduled = false
        private var lastNs = 0L

        private val cb = object : Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                scheduled = false
                val dt = if (lastNs == 0L) 0.016f else (frameTimeNanos - lastNs) / 1_000_000_000f
                lastNs = frameTimeNanos
                val more = solver.step(dt)
                onUpdate(solver.value, solver.velocity)
                if (more) {
                    scheduled = true
                    Choreographer.getInstance().postFrameCallback(this)
                } else {
                    lastNs = 0L
                }
            }
        }

        fun animateTo(target: Float, withVelocity: Float? = null) {
            if (withVelocity != null) {
                solver.setValueAndVelocity(solver.value, withVelocity)
            }
            if (isReducedMotion(context)) {
                solver.snapTo(target)
                onUpdate(target, 0f)
                return
            }
            solver.setTarget(target)
            if (!scheduled) {
                scheduled = true
                lastNs = 0L
                Choreographer.getInstance().postFrameCallback(cb)
            }
        }

        fun snapTo(target: Float) {
            cancel()
            solver.snapTo(target)
            onUpdate(target, 0f)
        }

        fun cancel() {
            Choreographer.getInstance().removeFrameCallback(cb)
            scheduled = false
            lastNs = 0L
        }
    }

    private fun isReducedMotion(ctx: Context?): Boolean {
        return try {
            ctx != null && MusicThemeManager.isReducedMotion(ctx)
        } catch (_: Throwable) {
            false
        }
    }
}
