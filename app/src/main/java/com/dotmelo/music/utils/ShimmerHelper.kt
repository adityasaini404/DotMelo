package com.dotmelo.music.utils
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import android.widget.LinearLayout
import androidx.core.graphics.ColorUtils
import com.dotmelo.music.music.MusicThemeManager

class ShimmerSkeletonView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    var cornerDp: Float = 14f

    constructor(context: Context, cornerDp: Float) : this(context) {
        this.cornerDp = cornerDp
    }

    private val dp = resources.displayMetrics.density
    private val rect = RectF()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val shaderMatrix = Matrix()
    private var gradient: LinearGradient? = null
    private var phase = -1f
    private var animator: ValueAnimator? = null

    fun refreshThemeColors() {
        val w = width.coerceAtLeast(180)
        val h = height.coerceAtLeast(64)
        val theme = MusicThemeManager.current(context)
        val baseColor = when {
            theme.isGlass -> ColorUtils.setAlphaComponent(theme.surfaceColor, if (theme.isLight) 170 else 130)
            theme.isLight -> ColorUtils.blendARGB(theme.surfaceColor, theme.elevatedColor, 0.45f)
            else -> theme.surfaceColor
        }
        val midSheen = if (theme.isLight) {
            ColorUtils.blendARGB(baseColor, Color.WHITE, 0.72f)
        } else {
            ColorUtils.blendARGB(baseColor, Color.WHITE, if (theme.isGlass) 0.24f else 0.14f)
        }
        val peakSheen = if (theme.isLight) {
            Color.WHITE
        } else {
            ColorUtils.blendARGB(baseColor, Color.WHITE, if (theme.isGlass) 0.36f else 0.22f)
        }
        strokePaint.strokeWidth = 1f * dp
        strokePaint.color = if (theme.isGlass) {
            ColorUtils.setAlphaComponent(Color.WHITE, if (theme.isLight) 200 else 68)
        } else {
            ColorUtils.setAlphaComponent(theme.strokeColor, 110)
        }
        gradient = LinearGradient(
            0f, 0f, w * 0.75f, h * 0.38f,
            intArrayOf(baseColor, midSheen, peakSheen, midSheen, baseColor),
            floatArrayOf(0f, 0.32f, 0.5f, 0.68f, 1f),
            Shader.TileMode.CLAMP
        )
        paint.shader = gradient
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0) return
        refreshThemeColors()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        startShimmer()
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        animator = null
        super.onDetachedFromWindow()
    }

    private fun startShimmer() {
        if (animator != null || MusicThemeManager.isReducedMotion(context)) return
        animator = ValueAnimator.ofFloat(-1.1f, 2.1f).apply {
            duration = 1350L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener { anim ->
                phase = anim.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        gradient?.let { grad ->
            shaderMatrix.setTranslate(w * phase, 0f)
            grad.setLocalMatrix(shaderMatrix)
        }
        rect.set(dp * 0.5f, dp * 0.5f, w - dp * 0.5f, h - dp * 0.5f)
        val r = cornerDp * dp
        canvas.drawRoundRect(rect, r, r, paint)
        canvas.drawRoundRect(rect, r, r, strokePaint)
    }
}

object ShimmerHelper {

    fun buildHomeSkeleton(context: Context): LinearLayout {
        val dp = context.resources.displayMetrics.density
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((16 * dp).toInt(), (10 * dp).toInt(), (16 * dp).toInt(), (24 * dp).toInt())
        }

        // Story / OTT Hub skeleton strip
        val hubRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = (18 * dp).toInt()
            }
        }
        repeat(5) { idx ->
            hubRow.addView(ShimmerSkeletonView(context, 16f).apply {
                layoutParams = LinearLayout.LayoutParams((62 * dp).toInt(), (62 * dp).toInt()).apply {
                    if (idx < 4) marginEnd = (10 * dp).toInt()
                }
            })
        }
        container.addView(hubRow)

        // Two section titles + horizontal poster skeletons
        repeat(2) { secIdx ->
            container.addView(ShimmerSkeletonView(context, 8f).apply {
                layoutParams = LinearLayout.LayoutParams((160 * dp).toInt(), (18 * dp).toInt()).apply {
                    bottomMargin = (12 * dp).toInt()
                    if (secIdx > 0) topMargin = (20 * dp).toInt()
                }
            })

            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            repeat(3) { cardIdx ->
                row.addView(ShimmerSkeletonView(context, 14f).apply {
                    layoutParams = LinearLayout.LayoutParams((114 * dp).toInt(), (166 * dp).toInt()).apply {
                        if (cardIdx < 2) marginEnd = (10 * dp).toInt()
                    }
                })
            }
            container.addView(row)
        }

        return container
    }

    fun buildEpisodeSkeletons(context: Context, count: Int = 4): LinearLayout {
        val dp = context.resources.displayMetrics.density
        val col = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        repeat(count) {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = (12 * dp).toInt()
                }
            }
            row.addView(ShimmerSkeletonView(context, 10f).apply {
                layoutParams = LinearLayout.LayoutParams((132 * dp).toInt(), (76 * dp).toInt())
            })
            val textCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = (12 * dp).toInt()
                }
            }
            textCol.addView(ShimmerSkeletonView(context, 6f).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    (16 * dp).toInt()
                ).apply {
                    bottomMargin = (8 * dp).toInt()
                }
            })
            textCol.addView(ShimmerSkeletonView(context, 6f).apply {
                layoutParams = LinearLayout.LayoutParams((110 * dp).toInt(), (12 * dp).toInt())
            })
            row.addView(textCol)
            col.addView(row)
        }
        return col
    }
}
