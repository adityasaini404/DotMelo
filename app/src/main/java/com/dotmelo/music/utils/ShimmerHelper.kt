package com.dotmelo.music.utils

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.Gravity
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
    var isCircle: Boolean = false

    constructor(context: Context, cornerDp: Float, isCircle: Boolean = false) : this(context) {
        this.cornerDp = cornerDp
        this.isCircle = isCircle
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
        val w = width.coerceAtLeast(160)
        val h = height.coerceAtLeast(48)
        val theme = MusicThemeManager.current(context)
        val m3 = MusicThemeManager.m3Tokens(theme)
        val baseColor = when {
            theme.isGlass -> ColorUtils.setAlphaComponent(theme.surfaceColor, if (theme.isLight) 168 else 128)
            theme.uiArchitecture == "material_you" -> m3.surfaceContainerHigh
            theme.isLight -> ColorUtils.blendARGB(theme.surfaceColor, theme.elevatedColor, 0.55f)
            else -> theme.surfaceColor
        }
        val midSheen = when {
            theme.uiArchitecture == "material_you" ->
                ColorUtils.blendARGB(baseColor, if (theme.isLight) Color.WHITE else theme.accentColor, if (theme.isLight) 0.58f else 0.16f)
            theme.isLight -> ColorUtils.blendARGB(baseColor, Color.WHITE, 0.72f)
            else -> ColorUtils.blendARGB(baseColor, Color.WHITE, if (theme.isGlass) 0.24f else 0.14f)
        }
        val peakSheen = when {
            theme.isLight -> Color.WHITE
            theme.isGlass -> ColorUtils.blendARGB(baseColor, Color.WHITE, 0.40f)
            theme.uiArchitecture == "material_you" -> ColorUtils.blendARGB(baseColor, theme.accentColor, 0.28f)
            else -> ColorUtils.blendARGB(baseColor, Color.WHITE, 0.22f)
        }
        strokePaint.strokeWidth = 1f * dp
        strokePaint.pathEffect = if (theme.isNothingMono) {
            DashPathEffect(floatArrayOf(2.5f * dp, 3.8f * dp), 0f)
        } else {
            null
        }
        strokePaint.color = when {
            theme.isGlass -> ColorUtils.setAlphaComponent(Color.WHITE, if (theme.isLight) 215 else 78)
            theme.uiArchitecture == "material_you" -> ColorUtils.setAlphaComponent(m3.outlineVariant, 90)
            else -> ColorUtils.setAlphaComponent(theme.strokeColor, 145)
        }
        gradient = LinearGradient(
            0f, 0f, w * 0.78f, h * 0.36f,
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
            duration = 1280L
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
        if (isCircle) {
            val radius = (minOf(w, h) / 2f) - dp
            canvas.drawCircle(w / 2f, h / 2f, radius, paint)
            canvas.drawCircle(w / 2f, h / 2f, radius, strokePaint)
        } else {
            val r = cornerDp * dp
            canvas.drawRoundRect(rect, r, r, paint)
            canvas.drawRoundRect(rect, r, r, strokePaint)
        }
    }
}

object ShimmerHelper {

    /**
     * Populates a full Facebook / WhatsApp / Spotify style Home Screen Skeleton directly below
     * the app header so initial load feels clean, cohesive, and theme-adaptive.
     */
    fun populateMusicHomeSkeleton(container: LinearLayout, context: Context) {
        container.removeAllViews()
        val dp = context.resources.displayMetrics.density
        val theme = MusicThemeManager.current(context)
        val cardRadius = when {
            theme.isNothingMono -> 14f
            theme.uiArchitecture == "material_you" -> 26f
            else -> 22f
        }
        val thumbRadius = when {
            theme.isNothingMono -> 10f
            theme.uiArchitecture == "material_you" -> 20f
            else -> 16f
        }

        // 1. Pill chips strip (Category & Mood chips skeleton)
        val chipRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (14 * dp).toInt() }
        }
        listOf(74, 92, 68, 86).forEachIndexed { idx, wDp ->
            chipRow.addView(ShimmerSkeletonView(context, 18f).apply {
                layoutParams = LinearLayout.LayoutParams((wDp * dp).toInt(), (32 * dp).toInt()).apply {
                    if (idx < 3) marginEnd = (8 * dp).toInt()
                }
            })
        }
        container.addView(chipRow)

        // 2. Hero Featured Carousel Skeleton
        container.addView(ShimmerSkeletonView(context, cardRadius).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (212 * dp).toInt()
            ).apply { bottomMargin = (14 * dp).toInt() }
        })

        // 3. Action Strip Skeleton (Avatar + 2 text bars + pill buttons)
        val mixRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (12 * dp).toInt() }
        }
        mixRow.addView(ShimmerSkeletonView(context, thumbRadius, isCircle = theme.uiArchitecture == "material_you").apply {
            layoutParams = LinearLayout.LayoutParams((46 * dp).toInt(), (46 * dp).toInt()).apply {
                marginEnd = (12 * dp).toInt()
            }
        })
        val mixCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        mixCol.addView(ShimmerSkeletonView(context, 6f).apply {
            layoutParams = LinearLayout.LayoutParams((135 * dp).toInt(), (11 * dp).toInt()).apply { bottomMargin = (6 * dp).toInt() }
        })
        mixCol.addView(ShimmerSkeletonView(context, 7f).apply {
            layoutParams = LinearLayout.LayoutParams((195 * dp).toInt(), (16 * dp).toInt())
        })
        mixRow.addView(mixCol)
        container.addView(mixRow)

        val actionBtnsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (18 * dp).toInt() }
        }
        repeat(3) { idx ->
            actionBtnsRow.addView(ShimmerSkeletonView(context, 18f).apply {
                layoutParams = LinearLayout.LayoutParams(0, (36 * dp).toInt(), 1f).apply {
                    if (idx < 2) marginEnd = (8 * dp).toInt()
                }
            })
        }
        container.addView(actionBtnsRow)

        // 4. Circular Artists Avatar Strip Skeleton
        container.addView(ShimmerSkeletonView(context, 6f).apply {
            layoutParams = LinearLayout.LayoutParams((136 * dp).toInt(), (14 * dp).toInt()).apply { bottomMargin = (10 * dp).toInt() }
        })
        val artistRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (18 * dp).toInt() }
        }
        repeat(4) { idx ->
            val col = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    if (idx < 3) marginEnd = (14 * dp).toInt()
                }
            }
            col.addView(ShimmerSkeletonView(context, 34f, isCircle = !theme.isNothingMono).apply {
                layoutParams = LinearLayout.LayoutParams((68 * dp).toInt(), (68 * dp).toInt()).apply { bottomMargin = (6 * dp).toInt() }
            })
            col.addView(ShimmerSkeletonView(context, 5f).apply {
                layoutParams = LinearLayout.LayoutParams((54 * dp).toInt(), (10 * dp).toInt())
            })
            artistRow.addView(col)
        }
        container.addView(artistRow)

        // 5. Sleek Compact Track List Skeleton Rows (fast & light)
        container.addView(ShimmerSkeletonView(context, 6f).apply {
            layoutParams = LinearLayout.LayoutParams((142 * dp).toInt(), (13 * dp).toInt()).apply { bottomMargin = (10 * dp).toInt() }
        })
        repeat(3) {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (10 * dp).toInt() }
            }
            row.addView(ShimmerSkeletonView(context, thumbRadius, isCircle = theme.uiArchitecture == "material_you").apply {
                layoutParams = LinearLayout.LayoutParams((52 * dp).toInt(), (52 * dp).toInt())
            })
            val textCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = (12 * dp).toInt()
                    marginEnd = (10 * dp).toInt()
                }
            }
            textCol.addView(ShimmerSkeletonView(context, 7f).apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, (15 * dp).toInt()).apply {
                    bottomMargin = (7 * dp).toInt()
                }
            })
            textCol.addView(ShimmerSkeletonView(context, 6f).apply {
                layoutParams = LinearLayout.LayoutParams((145 * dp).toInt(), (11 * dp).toInt())
            })
            row.addView(textCol)
            row.addView(ShimmerSkeletonView(context, 12f, isCircle = true).apply {
                layoutParams = LinearLayout.LayoutParams((28 * dp).toInt(), (28 * dp).toInt())
            })
            container.addView(row)
        }
    }

    fun buildHomeSkeleton(context: Context): LinearLayout {
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val dp = context.resources.displayMetrics.density
            setPadding((16 * dp).toInt(), (10 * dp).toInt(), (16 * dp).toInt(), (24 * dp).toInt())
        }
        populateMusicHomeSkeleton(container, context)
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
