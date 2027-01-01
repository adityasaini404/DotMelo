package com.dotmelo.music.music

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.View
import android.view.ViewGroup
import androidx.annotation.RequiresApi
import androidx.core.graphics.ColorUtils
import kotlin.math.max
import kotlin.math.min

/**
 * Reusable iOS 26-inspired Liquid Glass optical variants.
 */
enum class GlassVariant {
    SURFACE,
    BUTTON,
    NAV_BAR,
    NAV_LENS,
    PILL,
    SEARCH_FIELD,
    MENU,
    DIALOG,
    SHEET,
    FAB,
    PLAYER_CONTROL
}

/**
 * Physically inspired multi-layer Liquid Glass drawable supporting:
 * - Optical transparency tuned per theme brightness & reduced-transparency accessibility
 * - Curved outer-edge refraction rim (concentrated within 15–20px perimeter, zero center warp)
 * - Subtle chromatic edge dispersion (cool cyan & warm coral micro-separation on curves)
 * - Interactive directional specular spotlight tracking touch / drag / scroll
 * - Upper-left bright optical lip + lower edge thickness shading + crisp bevel stroke
 */
class LiquidGlassDrawable @JvmOverloads constructor(
    private val theme: MusicTheme,
    private val radiusDp: Float,
    private val density: Float,
    private val highlighted: Boolean = false,
    private val variant: GlassVariant = GlassVariant.SURFACE,
    private val reducedTransparency: Boolean = false
) : Drawable() {

    private val rect = RectF()
    private val innerClipRect = RectF()
    private val clipPath = Path()
    private val outerEdgePath = Path()

    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val refractionEdgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val specularPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val tintGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val topLipPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val lowerShadePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val chromaticCoolPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val chromaticWarmPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    private var specX = 0.24f
    private var specY = 0.16f
    private var specEngaged = false
    private var pressAmount = 0f

    fun setSpecularFocus(normX: Float, normY: Float, engaged: Boolean) {
        val nx = normX.coerceIn(0f, 1f)
        val ny = normY.coerceIn(0f, 1f)
        if (kotlin.math.abs(specX - nx) > 0.015f || kotlin.math.abs(specY - ny) > 0.015f || specEngaged != engaged) {
            specX = nx
            specY = ny
            specEngaged = engaged
            rebuildSpecularShader()
            invalidateSelf()
        }
    }

    fun setPressProgress(amount: Float) {
        val c = amount.coerceIn(0f, 1.3f)
        if (kotlin.math.abs(pressAmount - c) > 0.02f) {
            pressAmount = c
            rebuildShaders(bounds)
            invalidateSelf()
        }
    }

    override fun onBoundsChange(bounds: Rect) {
        super.onBoundsChange(bounds)
        rebuildShaders(bounds)
    }

    private fun rebuildShaders(b: Rect) {
        val w = b.width().toFloat().coerceAtLeast(1f)
        val h = b.height().toFloat().coerceAtLeast(1f)
        val inset = 1.0f * density
        rect.set(
            b.left + inset,
            b.top + inset,
            b.right - inset,
            b.bottom - inset
        )
        val radiusPx = min(radiusDp * density, min(rect.width(), rect.height()) * 0.5f)
        clipPath.reset()
        clipPath.addRoundRect(rect, radiusPx, radiusPx, Path.Direction.CW)

        val denseSurface = variant == GlassVariant.DIALOG || variant == GlassVariant.SHEET || variant == GlassVariant.MENU
        val isNavLens = variant == GlassVariant.NAV_LENS
        val isNavBar = variant == GlassVariant.NAV_BAR
        val isFabOrBtn = variant == GlassVariant.BUTTON || variant == GlassVariant.FAB || variant == GlassVariant.PLAYER_CONTROL

        if (reducedTransparency) {
            // Solid high-contrast accessibility fallback preserving rounded polish
            val solidBase = if (theme.isLight) {
                ColorUtils.blendARGB(Color.WHITE, theme.surfaceColor, 0.35f)
            } else {
                ColorUtils.blendARGB(theme.surfaceColor, theme.elevatedColor, 0.45f)
            }
            val topSolid = if (highlighted) ColorUtils.blendARGB(solidBase, theme.accentColor, 0.16f) else solidBase
            bodyPaint.shader = LinearGradient(
                rect.left, rect.top, rect.left, rect.bottom,
                intArrayOf(topSolid, solidBase),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP
            )
        } else {
            val alphaBoost = when {
                denseSurface -> 48
                isNavBar -> 18
                isNavLens -> 26
                isFabOrBtn -> 22
                else -> 0
            } + (pressAmount * 18f).toInt()

            val topFill = if (theme.isLight) {
                val baseA = (214 + alphaBoost).coerceAtMost(248)
                ColorUtils.setAlphaComponent(ColorUtils.blendARGB(Color.WHITE, Color.parseColor("#E6F0FF"), 0.14f), baseA)
            } else {
                val baseA = (if (highlighted) 172 else 140) + alphaBoost
                ColorUtils.setAlphaComponent(
                    ColorUtils.blendARGB(theme.elevatedColor, Color.WHITE, if (isNavLens || highlighted) 0.28f else 0.18f),
                    baseA.coerceAtMost(236)
                )
            }
            val midFill = if (theme.isLight) {
                val baseA = (176 + alphaBoost).coerceAtMost(238)
                ColorUtils.setAlphaComponent(Color.parseColor("#ECF4FE"), baseA)
            } else {
                val baseA = (if (highlighted) 146 else 112) + alphaBoost
                ColorUtils.setAlphaComponent(
                    ColorUtils.blendARGB(theme.surfaceColor, Color.parseColor("#0F172A"), 0.22f),
                    baseA.coerceAtMost(224)
                )
            }
            val botFill = if (theme.isLight) {
                val baseA = (196 + alphaBoost).coerceAtMost(242)
                ColorUtils.setAlphaComponent(
                    ColorUtils.blendARGB(Color.parseColor("#DFECFA"), theme.accentColor, if (highlighted) 0.14f else 0.05f),
                    baseA
                )
            } else {
                val baseA = (if (highlighted) 174 else 144) + alphaBoost
                ColorUtils.setAlphaComponent(
                    ColorUtils.blendARGB(theme.surfaceColor, theme.accentEndColor, if (highlighted || isNavLens) 0.22f else 0.08f),
                    baseA.coerceAtMost(234)
                )
            }
            bodyPaint.shader = LinearGradient(
                rect.left, rect.top, rect.left, rect.bottom,
                intArrayOf(topFill, midFill, botFill),
                floatArrayOf(0f, 0.46f, 1f),
                Shader.TileMode.CLAMP
            )
        }

        // Edge refraction meniscus concentrated strictly within outer ~16px perimeter (0 at center)
        val bandPx = min(18f * density, min(w, h) * 0.22f).coerceAtLeast(6f * density)
        refractionEdgePaint.strokeWidth = bandPx
        refractionEdgePaint.shader = LinearGradient(
            rect.left, rect.top, rect.right, rect.bottom,
            intArrayOf(
                ColorUtils.setAlphaComponent(Color.WHITE, if (theme.isLight) 78 else if (isNavLens) 54 else 32),
                ColorUtils.setAlphaComponent(Color.WHITE, if (theme.isLight) 16 else 8),
                ColorUtils.setAlphaComponent(theme.accentColor, if (isNavLens || highlighted) 36 else 16)
            ),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )

        // Dynamic tint glow centered subtly at bottom-right
        val glowAlpha = if (highlighted || isNavLens) (if (theme.isLight) 38 else 56) else (if (theme.isLight) 16 else 24)
        tintGlowPaint.shader = RadialGradient(
            rect.right - w * 0.18f,
            rect.bottom - h * 0.14f,
            max(w, h) * 0.72f,
            intArrayOf(ColorUtils.setAlphaComponent(theme.accentColor, glowAlpha), Color.TRANSPARENT),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP
        )

        // Subtle optical chromatic dispersion (cyan-blue top-left rim vs muted coral-violet bottom-right rim)
        val chrAlpha = if (reducedTransparency) 0 else if (isNavLens || highlighted) 64 else 38
        chromaticCoolPaint.strokeWidth = 1.0f * density
        chromaticCoolPaint.color = ColorUtils.setAlphaComponent(Color.parseColor("#38BDF8"), chrAlpha)
        chromaticWarmPaint.strokeWidth = 1.0f * density
        chromaticWarmPaint.color = ColorUtils.setAlphaComponent(Color.parseColor("#FB7185"), (chrAlpha * 0.85f).toInt())

        // Upper-left crisp highlight lip & lower depth edge shading
        topLipPaint.strokeWidth = (if (isNavLens) 1.55f else 1.2f) * density
        topLipPaint.shader = LinearGradient(
            rect.left, rect.top, rect.left + w * 0.65f, rect.top + h * 0.65f,
            intArrayOf(
                ColorUtils.setAlphaComponent(Color.WHITE, if (theme.isLight) 245 else if (isNavLens) 205 else 155),
                Color.TRANSPARENT
            ),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP
        )
        lowerShadePaint.strokeWidth = 1.2f * density
        lowerShadePaint.shader = LinearGradient(
            rect.left + w * 0.35f, rect.top + h * 0.40f, rect.right, rect.bottom,
            intArrayOf(
                Color.TRANSPARENT,
                ColorUtils.setAlphaComponent(if (theme.isLight) Color.parseColor("#64748B") else Color.BLACK, if (theme.isLight) 54 else 92)
            ),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP
        )

        // Main outer optical hairline stroke
        strokePaint.strokeWidth = (if (highlighted || isNavLens) 1.45f else 1.05f) * density
        val rimStart = when {
            highlighted || isNavLens -> ColorUtils.blendARGB(theme.accentColor, Color.WHITE, 0.56f)
            theme.isLight -> Color.parseColor("#F5FFFFFF")
            else -> Color.parseColor("#90FFFFFF")
        }
        val rimMid = if (theme.isLight) Color.parseColor("#B0CBD5E1") else Color.parseColor("#2AFFFFFF")
        val rimEnd = when {
            highlighted || isNavLens -> ColorUtils.setAlphaComponent(theme.accentEndColor, 185)
            theme.isLight -> Color.parseColor("#C8D6E6FB")
            else -> ColorUtils.setAlphaComponent(theme.accentColor, 95)
        }
        strokePaint.shader = LinearGradient(
            rect.left, rect.top, rect.right, rect.bottom,
            intArrayOf(rimStart, rimMid, rimEnd),
            floatArrayOf(0f, 0.52f, 1f),
            Shader.TileMode.CLAMP
        )

        rebuildSpecularShader()
    }

    private fun rebuildSpecularShader() {
        val w = bounds.width().toFloat().coerceAtLeast(1f)
        val h = bounds.height().toFloat().coerceAtLeast(1f)
        val cx = rect.left + w * specX
        val cy = rect.top + h * specY
        val radius = max(w, h) * (if (specEngaged) 0.62f else 0.78f)
        val peakA = when {
            reducedTransparency -> 0
            theme.isLight -> if (specEngaged) 152 else 108
            else -> if (specEngaged) 82 else 46
        }
        val midA = (peakA * 0.35f).toInt()
        specularPaint.shader = RadialGradient(
            cx,
            cy,
            radius.coerceAtLeast(8f),
            intArrayOf(
                ColorUtils.setAlphaComponent(Color.WHITE, peakA),
                ColorUtils.setAlphaComponent(Color.WHITE, midA),
                Color.TRANSPARENT
            ),
            floatArrayOf(0f, 0.45f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    override fun draw(canvas: Canvas) {
        if (rect.width() <= 1f || rect.height() <= 1f) return
        val r = min(radiusDp * density, min(rect.width(), rect.height()) * 0.5f)
        val save = canvas.save()
        canvas.clipPath(clipPath)
        canvas.drawRect(rect, bodyPaint)
        canvas.drawRect(rect, tintGlowPaint)
        if (!reducedTransparency) {
            // Concentrated curved edge thickness band (stays strictly on outer 15-20px edge)
            canvas.drawRoundRect(rect, r, r, refractionEdgePaint)
            canvas.drawRect(rect, specularPaint)
            // Micro chromatic edge dispersion inside curved boundary
            val chrShift = 0.9f * density
            innerClipRect.set(rect.left - chrShift, rect.top - chrShift, rect.right - chrShift, rect.bottom - chrShift)
            canvas.drawRoundRect(innerClipRect, r, r, chromaticCoolPaint)
            innerClipRect.set(rect.left + chrShift, rect.top + chrShift, rect.right + chrShift, rect.bottom + chrShift)
            canvas.drawRoundRect(innerClipRect, r, r, chromaticWarmPaint)
        }
        canvas.drawRoundRect(rect, r, r, lowerShadePaint)
        canvas.drawRoundRect(rect, r, r, topLipPaint)
        canvas.restoreToCount(save)
        canvas.drawRoundRect(rect, r, r, strokePaint)
    }

    override fun setAlpha(alpha: Int) {
        bodyPaint.alpha = alpha
        refractionEdgePaint.alpha = alpha
        specularPaint.alpha = alpha
        tintGlowPaint.alpha = alpha
        topLipPaint.alpha = alpha
        lowerShadePaint.alpha = alpha
        strokePaint.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        bodyPaint.colorFilter = colorFilter
        strokePaint.colorFilter = colorFilter
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

/**
 * Centralized helpers for iOS 26 Liquid Glass system capabilities:
 * - API 33+ AGSL GPU curved-edge optical refraction & restrained chromatic aberration
 * - API 31+ Progressive vertical header blur (0px bottom -> ~20px top)
 * - WCAG >= 4.5:1 foreground contrast & reduced-transparency fallback utilities
 */
object LiquidGlassSystem {

    // AGSL optical curved-edge displacement: ~0 distortion in center, mild refraction + chromatic split at outer 16px edge
    private const val AGSL_EDGE_REFRACT_SRC = """
        uniform shader content;
        uniform float2 size;
        uniform float cornerRadius;
        uniform float strength;
        float sdRoundRect(float2 p, float2 b, float r) {
            float2 q = abs(p) - b + float2(r);
            return min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - r;
        }
        half4 main(float2 coord) {
            float2 halfSize = size * 0.5;
            float2 centered = coord - halfSize;
            float d = sdRoundRect(centered, halfSize, cornerRadius);
            float rimDist = clamp(-d, 0.0, 22.0);
            float edgeFactor = 1.0 - smoothstep(0.0, 18.0, rimDist);
            float2 dir = length(centered) > 0.001 ? normalize(centered) : float2(0.0, 0.0);
            float disp = edgeFactor * strength;
            half4 rCol = content.eval(coord - dir * (disp * 1.18));
            half4 gCol = content.eval(coord - dir * disp);
            half4 bCol = content.eval(coord - dir * (disp * 0.78));
            return half4(rCol.r, gCol.g, bCol.b, gCol.a);
        }
    """

    /**
     * Applies optional API 33+ GPU edge refraction on glass lens/pill containers without distorting center text.
     */
    fun applyOpticalEdgeRefraction(
        targetView: View,
        cornerRadiusPx: Float,
        enabled: Boolean,
        strengthPx: Float = 2.4f
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        if (!enabled || targetView.width <= 4 || targetView.height <= 4) {
            targetView.setRenderEffect(null)
            return
        }
        runCatching {
            val shader = RuntimeShader(AGSL_EDGE_REFRACT_SRC)
            shader.setFloatUniform("size", targetView.width.toFloat(), targetView.height.toFloat())
            shader.setFloatUniform("cornerRadius", cornerRadiusPx)
            shader.setFloatUniform("strength", strengthPx)
            targetView.setRenderEffect(RenderEffect.createRuntimeShaderEffect(shader, "content"))
        }.onFailure {
            targetView.setRenderEffect(null)
        }
    }

    /**
     * Progressive top header mist + blur transition (0px at bottom edge -> ~20px top scrim & blur),
     * preventing any hard horizontal cutoff over bright or dark artwork.
     */
    fun updateProgressiveHeaderBackdrop(
        backdropBandsContainer: ViewGroup,
        scrimOverlay: View,
        scrollY: Int,
        theme: MusicTheme,
        density: Float
    ) {
        val progress = (scrollY / (92f * density)).coerceIn(0f, 1f)
        backdropBandsContainer.alpha = progress

        val baseFill = if (theme.isLight) {
            Color.parseColor("#F4F8FF")
        } else {
            ColorUtils.blendARGB(theme.bgTopColor, Color.parseColor("#0A1020"), 0.45f)
        }
        scrimOverlay.background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(
                ColorUtils.setAlphaComponent(baseFill, (226 * (0.28f + 0.72f * progress)).toInt().coerceIn(0, 232)),
                ColorUtils.setAlphaComponent(baseFill, (148 * progress).toInt().coerceIn(0, 170)),
                ColorUtils.setAlphaComponent(baseFill, (46 * progress).toInt().coerceIn(0, 60)),
                Color.TRANSPARENT
            )
        )

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !MusicThemeManager.isReducedTransparency(backdropBandsContainer.context)) {
            val bandCount = backdropBandsContainer.childCount
            for (i in 0 until bandCount) {
                val child = backdropBandsContainer.getChildAt(i)
                val frac = 1f - (i.toFloat() / max(1, bandCount - 1).toFloat())
                val blurR = (20f * frac * progress).coerceIn(0f, 22f)
                if (blurR >= 1.5f) {
                    child.setRenderEffect(RenderEffect.createBlurEffect(blurR, blurR, Shader.TileMode.CLAMP))
                } else {
                    child.setRenderEffect(null)
                }
            }
        }
    }

    /**
     * Guarantees >= 4.5:1 foreground contrast ratio over a dynamic background color.
     */
    fun ensureReadableForeground(bgColor: Int, lightPreferred: Int = Color.WHITE, darkPreferred: Int = Color.parseColor("#0F172A")): Int {
        val cLight = ColorUtils.calculateContrast(lightPreferred, ColorUtils.setAlphaComponent(bgColor, 255))
        val cDark = ColorUtils.calculateContrast(darkPreferred, ColorUtils.setAlphaComponent(bgColor, 255))
        return if (cLight >= cDark && cLight >= 4.5) lightPreferred
        else if (cDark >= 4.5) darkPreferred
        else if (ColorUtils.calculateLuminance(bgColor) > 0.45) Color.BLACK else Color.WHITE
    }
}
