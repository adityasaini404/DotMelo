package com.dotmelo.music.music

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import androidx.core.graphics.ColorUtils

/**
 * Multi-layered translucent Liquid Glass surface drawable with diagonal optical sheen,
 * subtle accent luminescence, and luminous edge specular stroke.
 */
class LiquidGlassDrawable(
    private val theme: MusicTheme,
    private val radiusDp: Float,
    private val density: Float,
    private val highlighted: Boolean = false
) : Drawable() {

    private val rect = RectF()
    private val clipPath = Path()
    private val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val tintGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    override fun onBoundsChange(bounds: Rect) {
        super.onBoundsChange(bounds)
        val w = bounds.width().toFloat().coerceAtLeast(1f)
        val h = bounds.height().toFloat().coerceAtLeast(1f)
        val inset = 0.75f * density
        rect.set(
            bounds.left + inset,
            bounds.top + inset,
            bounds.right - inset,
            bounds.bottom - inset
        )
        val radiusPx = radiusDp * density
        clipPath.reset()
        clipPath.addRoundRect(rect, radiusPx, radiusPx, Path.Direction.CW)

        val topFill = if (theme.isLight) {
            Color.parseColor("#E8FFFFFF")
        } else {
            ColorUtils.setAlphaComponent(
                ColorUtils.blendARGB(theme.elevatedColor, Color.WHITE, 0.22f),
                if (highlighted) 172 else 142
            )
        }
        val midFill = if (theme.isLight) {
            Color.parseColor("#B6EEF5FF")
        } else {
            ColorUtils.setAlphaComponent(theme.surfaceColor, if (highlighted) 152 else 118)
        }
        val botFill = if (theme.isLight) {
            Color.parseColor("#D4E1ECFD")
        } else {
            ColorUtils.setAlphaComponent(
                ColorUtils.blendARGB(theme.surfaceColor, theme.accentEndColor, if (highlighted) 0.22f else 0.10f),
                164
            )
        }
        bodyPaint.shader = LinearGradient(
            rect.left, rect.top, rect.left, rect.bottom,
            intArrayOf(topFill, midFill, botFill),
            floatArrayOf(0f, 0.48f, 1f),
            Shader.TileMode.CLAMP
        )

        val sheenPeak = if (theme.isLight) Color.parseColor("#88FFFFFF") else Color.parseColor("#32FFFFFF")
        val sheenMid = if (theme.isLight) Color.parseColor("#2AFFFFFF") else Color.parseColor("#12FFFFFF")
        sheenPaint.shader = LinearGradient(
            rect.left, rect.top, rect.left + w * 0.78f, rect.top + h * 0.72f,
            intArrayOf(sheenPeak, sheenMid, Color.TRANSPARENT),
            floatArrayOf(0f, 0.42f, 1f),
            Shader.TileMode.CLAMP
        )

        val glowColor = if (highlighted) {
            ColorUtils.setAlphaComponent(theme.accentColor, if (theme.isLight) 42 else 58)
        } else {
            ColorUtils.setAlphaComponent(theme.accentColor, if (theme.isLight) 20 else 28)
        }
        tintGlowPaint.shader = RadialGradient(
            rect.right - w * 0.15f,
            rect.bottom - h * 0.15f,
            maxOf(w, h) * 0.75f,
            intArrayOf(glowColor, Color.TRANSPARENT),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP
        )

        strokePaint.strokeWidth = (if (highlighted) 1.65f else 1.2f) * density
        val rimStart = if (highlighted) {
            ColorUtils.blendARGB(theme.accentColor, Color.WHITE, 0.42f)
        } else if (theme.isLight) {
            Color.parseColor("#FAFFFFFF")
        } else {
            Color.parseColor("#8CFFFFFF")
        }
        val rimMid = if (theme.isLight) Color.parseColor("#80D6E4FA") else Color.parseColor("#2EFFFFFF")
        val rimEnd = if (highlighted) {
            ColorUtils.setAlphaComponent(theme.accentEndColor, 195)
        } else if (theme.isLight) {
            Color.parseColor("#C2FFFFFF")
        } else {
            ColorUtils.setAlphaComponent(theme.accentColor, 110)
        }
        strokePaint.shader = LinearGradient(
            rect.left, rect.top, rect.right, rect.bottom,
            intArrayOf(rimStart, rimMid, rimEnd),
            floatArrayOf(0f, 0.52f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    override fun draw(canvas: Canvas) {
        if (rect.width() <= 1f || rect.height() <= 1f) return
        val save = canvas.save()
        canvas.clipPath(clipPath)
        canvas.drawRect(rect, bodyPaint)
        canvas.drawRect(rect, tintGlowPaint)
        canvas.drawRect(rect, sheenPaint)
        canvas.restoreToCount(save)
        val r = radiusDp * density
        canvas.drawRoundRect(rect, r, r, strokePaint)
    }

    override fun setAlpha(alpha: Int) {
        bodyPaint.alpha = alpha
        sheenPaint.alpha = alpha
        tintGlowPaint.alpha = alpha
        strokePaint.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        bodyPaint.colorFilter = colorFilter
        strokePaint.colorFilter = colorFilter
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
