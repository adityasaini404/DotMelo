package com.dotmelo.music.music

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.text.TextUtils
import android.util.AttributeSet
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Floating iOS 26-style Liquid Glass bottom navigation capsule featuring:
 * - Quiet flat selection pill at rest
 * - Curved lifted optical glass lens on press or continuous horizontal finger drag
 * - ~1.10x icon + label magnification behind the lens while dragging
 * - Velocity-aware directional stretch (strictly capped at 30%)
 * - Interruptible ~450ms damped spring snap preserving live momentum on reversal
 */
class LiquidGlassNavBar @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    data class NavTab(
        val menuId: Int,
        val sectionId: String,
        val title: String,
        val iconRes: Int
    )

    private val dp = resources.displayMetrics.density
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

    private var theme: MusicTheme = MusicThemeManager.current(context)
    private var tabs: List<NavTab> = emptyList()
    private var selectedIndex: Int = 0
    private var hoverIndex: Int = 0
    private var onTabSelected: ((NavTab) -> Unit)? = null

    private val barBgView: View
    private val lensView: View
    private val itemsRow: LinearLayout
    private val slotHolders = mutableListOf<SlotHolder>()

    private val restFillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val restRect = RectF()

    private var barGlassDrawable: LiquidGlassDrawable? = null
    private var lensGlassDrawable: LiquidGlassDrawable? = null

    private var currentLensX = 0f
    private var currentLift = 0f
    private var currentStretch = 1f
    private var isDragging = false
    private var downX = 0f
    private var downY = 0f
    private var dragStartLensX = 0f
    private var lastTrackX = 0f
    private var velocityTracker: VelocityTracker? = null

    private val lensXSpring = LiquidSpring.FloatSpringDriver(context, 0f, LiquidSpring.SPEC_NAV_LENS) { x, vx ->
        currentLensX = x
        if (isDragging) {
            // Live velocity stretch handled in drag/release, gentle decay here
            applyLensGeometry(vx)
        } else {
            applyLensGeometry(vx)
        }
    }

    private val liftSpring = LiquidSpring.FloatSpringDriver(context, 0f, LiquidSpring.SPEC_PRESS) { lift, _ ->
        currentLift = lift
        applyLensGeometry(0f)
        updateSlotMagnification()
    }

    private data class SlotHolder(
        val container: LinearLayout,
        val icon: ImageView,
        val label: TextView
    )

    init {
        setWillNotDraw(false)
        clipChildren = false
        clipToPadding = false

        barBgView = View(context).apply {
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        }
        addView(barBgView)

        lensView = View(context).apply {
            visibility = View.INVISIBLE
            layoutParams = LayoutParams(0, LayoutParams.MATCH_PARENT)
        }
        addView(lensView)

        itemsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding((6 * dp).toInt(), (4 * dp).toInt(), (6 * dp).toInt(), (4 * dp).toInt())
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        }
        addView(itemsRow)
    }

    fun configureTabs(newTabs: List<NavTab>, activeMenuId: Int, listener: (NavTab) -> Unit) {
        onTabSelected = listener
        val sameTabs = tabs.size == newTabs.size && tabs.indices.all { tabs[it].menuId == newTabs[it].menuId }
        tabs = newTabs
        if (!sameTabs) {
            itemsRow.removeAllViews()
            slotHolders.clear()
            newTabs.forEachIndexed { idx, tab ->
                val col = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    isFocusable = true
                    isClickable = false
                    contentDescription = tab.title
                    clipChildren = false
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
                }
                val icon = ImageView(context).apply {
                    setImageResource(tab.iconRes)
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    layoutParams = LinearLayout.LayoutParams((22 * dp).toInt(), (22 * dp).toInt())
                }
                val label = TextView(context).apply {
                    text = tab.title
                    textSize = 10.5f
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    gravity = Gravity.CENTER
                    setTypeface(null, android.graphics.Typeface.BOLD)
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = (2 * dp).toInt() }
                }
                col.addView(icon)
                col.addView(label)
                itemsRow.addView(col)
                slotHolders.add(SlotHolder(col, icon, label))
            }
        }
        val idx = newTabs.indexOfFirst { it.menuId == activeMenuId }.coerceAtLeast(0)
        setSelectedIndex(idx, animate = false)
        applyTheme(MusicThemeManager.current(context))
    }

    fun setSelectedMenuId(menuId: Int, animate: Boolean = true) {
        val idx = tabs.indexOfFirst { it.menuId == menuId }
        if (idx >= 0) {
            setSelectedIndex(idx, animate)
        }
    }

    private fun setSelectedIndex(idx: Int, animate: Boolean) {
        if (tabs.isEmpty()) return
        val clamped = idx.coerceIn(0, tabs.lastIndex)
        selectedIndex = clamped
        hoverIndex = clamped
        updateSlotColors()
        post {
            val targetX = xForIndex(clamped)
            if (animate) {
                lensXSpring.animateTo(targetX)
            } else {
                lensXSpring.snapTo(targetX)
            }
        }
    }

    fun applyTheme(newTheme: MusicTheme) {
        theme = newTheme
        val reducedTransp = MusicThemeManager.isReducedTransparency(context)
        barGlassDrawable = LiquidGlassDrawable(
            theme = newTheme,
            radiusDp = 31f,
            density = dp,
            highlighted = false,
            variant = GlassVariant.NAV_BAR,
            reducedTransparency = reducedTransp
        )
        barBgView.background = barGlassDrawable

        lensGlassDrawable = LiquidGlassDrawable(
            theme = newTheme,
            radiusDp = 26f,
            density = dp,
            highlighted = true,
            variant = GlassVariant.NAV_LENS,
            reducedTransparency = reducedTransp
        )
        lensView.background = lensGlassDrawable
        lensView.visibility = if (tabs.isNotEmpty()) View.VISIBLE else View.INVISIBLE

        updateSlotColors()
        invalidate()
    }

    private fun slotWidthPx(): Float {
        if (tabs.isEmpty()) return 0f
        val innerW = (width - (12 * dp)).coerceAtLeast(1f)
        return innerW / tabs.size.toFloat()
    }

    private fun lensWidthPx(): Float = (slotWidthPx() - 2f * dp).coerceAtLeast(48f * dp)

    private fun xForIndex(idx: Int): Float {
        val sw = slotWidthPx()
        val lw = lensWidthPx()
        val padStart = 6f * dp
        return padStart + idx * sw + (sw - lw) * 0.5f
    }

    private fun nearestIndexForCenterX(centerX: Float): Int {
        if (tabs.isEmpty()) return 0
        val sw = slotWidthPx().coerceAtLeast(1f)
        val rel = ((centerX - 6f * dp) / sw).toInt()
        // Use rounded fractional center
        val exact = (((centerX - 6f * dp) / sw) - 0.5f).roundToInt()
        return exact.coerceIn(0, tabs.lastIndex)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val lw = lensWidthPx().toInt()
        val lh = (h - (10 * dp).toInt()).coerceAtLeast((44 * dp).toInt())
        lensView.layoutParams = (lensView.layoutParams as LayoutParams).apply {
            width = lw
            height = lh
            gravity = Gravity.CENTER_VERTICAL
        }
        val targetX = xForIndex(selectedIndex)
        lensXSpring.snapTo(targetX)
        lensView.post {
            val reducedTransp = MusicThemeManager.isReducedTransparency(context)
            LiquidGlassSystem.applyOpticalEdgeRefraction(
                lensView,
                26f * dp,
                enabled = !reducedTransp && theme.isGlass
            )
        }
    }

    private fun applyLensGeometry(velocityX: Float) {
        if (tabs.isEmpty() || width <= 0) return
        val lw = lensWidthPx()
        val minX = 4f * dp
        val maxX = (width - lw - 4f * dp).coerceAtLeast(minX)
        val clampedX = currentLensX.coerceIn(minX, maxX)
        lensView.translationX = clampedX

        // Velocity stretch capped strictly at 30% (1.30x) + lifted glass thickness zoom (~1.06x)
        val rawStretch = if (currentLift > 0.05f || abs(velocityX) > 20f) {
            LiquidSpring.computeVelocityStretch(velocityX, 1750f)
        } else {
            1f
        }
        currentStretch = 1f + (rawStretch - 1f) * max(0.35f, currentLift)
        val liftZoom = 1f + 0.06f * currentLift
        val invSquash = 1f / sqrt(currentStretch)
        lensView.scaleX = currentStretch * liftZoom
        lensView.scaleY = invSquash * liftZoom
        lensView.translationY = -2.2f * dp * currentLift
        lensView.elevation = (2f + 10f * currentLift) * dp

        // Keep quiet flat selection pill at rest, crisp optical lens when pressed/dragged
        lensView.alpha = 0.25f + 0.75f * currentLift
        lensGlassDrawable?.setPressProgress(currentLift)

        val normCenterX = ((clampedX + lw * 0.5f) / width.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
        barGlassDrawable?.setSpecularFocus(normCenterX, 0.25f, currentLift > 0.1f)
        lensGlassDrawable?.setSpecularFocus(0.3f, 0.18f, currentLift > 0.1f)

        updateSlotMagnification()
        invalidate()
    }

    private fun updateSlotMagnification() {
        if (slotHolders.isEmpty() || width <= 0) return
        val lw = lensWidthPx()
        val lensCenter = currentLensX + lw * 0.5f
        val sw = slotWidthPx().coerceAtLeast(1f)
        slotHolders.forEachIndexed { idx, slot ->
            val slotCenter = 6f * dp + idx * sw + sw * 0.5f
            val dist = abs(lensCenter - slotCenter)
            val overlap = (1f - (dist / (sw * 0.88f))).coerceIn(0f, 1f)
            // ~1.10x magnification inside the lifted curved lens; quiet 1.0x at rest
            val targetZoom = if (currentLift > 0.02f) {
                1f + 0.10f * overlap * currentLift
            } else {
                if (idx == selectedIndex) 1.02f else 1f
            }
            slot.icon.scaleX = targetZoom
            slot.icon.scaleY = targetZoom
            slot.label.scaleX = 1f + (targetZoom - 1f) * 0.65f
            slot.label.scaleY = 1f + (targetZoom - 1f) * 0.65f
            val showLabel = idx == hoverIndex || idx == selectedIndex
            slot.label.alpha = if (showLabel) 1f else 0.72f
        }
    }

    private fun updateSlotColors() {
        val activeCol = theme.accentColor
        val mutedCol = theme.mutedTextColor
        val activeTint = ColorStateList.valueOf(activeCol)
        val mutedTint = ColorStateList.valueOf(mutedCol)
        val activeHighlight = if (currentLift > 0.15f) hoverIndex else selectedIndex
        slotHolders.forEachIndexed { idx, slot ->
            val active = idx == activeHighlight
            slot.icon.imageTintList = if (active) activeTint else mutedTint
            slot.label.setTextColor(if (active) activeCol else mutedCol)
        }
    }

    override fun dispatchDraw(canvas: Canvas) {
        // Draw quiet flat resting pill behind icons when lens is at rest
        if (tabs.isNotEmpty() && width > 0 && height > 0) {
            val lw = lensWidthPx()
            val rx = currentLensX.coerceIn(6f * dp, (width - lw - 6f * dp).coerceAtLeast(6f * dp))
            restRect.set(rx, 5f * dp, rx + lw, height - 5f * dp)
            val alpha = ((1f - currentLift * 0.6f) * (if (theme.isLight) 42 else 52)).toInt().coerceIn(0, 65)
            restFillPaint.color = ColorUtils.setAlphaComponent(theme.accentColor, alpha)
            canvas.drawRoundRect(restRect, 24f * dp, 24f * dp, restFillPaint)
        }
        super.dispatchDraw(canvas)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (tabs.isEmpty() || width <= 0) return false
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                velocityTracker?.recycle()
                velocityTracker = VelocityTracker.obtain().also { it.addMovement(ev) }
                downX = ev.x
                downY = ev.y
                lastTrackX = ev.x
                dragStartLensX = currentLensX
                isDragging = false
                // Interrupt ongoing motion smoothly without resetting
                liftSpring.animateTo(1f)
                val tappedIdx = nearestIndexForCenterX(ev.x)
                if (tappedIdx != hoverIndex) {
                    hoverIndex = tappedIdx
                    updateSlotColors()
                }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                velocityTracker?.addMovement(ev)
                val dx = ev.x - downX
                if (!isDragging && abs(dx) > touchSlop * 0.45f) {
                    isDragging = true
                    dragStartLensX = (ev.x - lensWidthPx() * 0.5f)
                }
                if (isDragging) {
                    velocityTracker?.computeCurrentVelocity(1000)
                    val vx = velocityTracker?.xVelocity ?: 0f
                    val lw = lensWidthPx()
                    val minX = 4f * dp
                    val maxX = (width - lw - 4f * dp).coerceAtLeast(minX)
                    val targetX = (ev.x - lw * 0.5f).coerceIn(minX, maxX)
                    lensXSpring.animateTo(targetX, vx * 0.45f)
                    val nextHover = nearestIndexForCenterX(targetX + lw * 0.5f)
                    if (nextHover != hoverIndex) {
                        hoverIndex = nextHover
                        MusicHaptics.tick(this)
                        updateSlotColors()
                    }
                }
                lastTrackX = ev.x
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                velocityTracker?.addMovement(ev)
                velocityTracker?.computeCurrentVelocity(1000)
                val vx = velocityTracker?.xVelocity ?: 0f
                velocityTracker?.recycle()
                velocityTracker = null

                val lw = lensWidthPx()
                val targetIdx = if (isDragging) {
                    val projectedCenter = (currentLensX + lw * 0.5f) + vx * 0.08f
                    nearestIndexForCenterX(projectedCenter)
                } else {
                    nearestIndexForCenterX(ev.x)
                }
                isDragging = false
                val targetX = xForIndex(targetIdx)
                lensXSpring.animateTo(targetX, vx * 0.55f)
                liftSpring.animateTo(0f)

                val changed = targetIdx != selectedIndex
                selectedIndex = targetIdx
                hoverIndex = targetIdx
                updateSlotColors()
                if (ev.actionMasked == MotionEvent.ACTION_UP) {
                    if (changed) MusicHaptics.confirm(this) else MusicHaptics.tick(this)
                    tabs.getOrNull(targetIdx)?.let { tab ->
                        onTabSelected?.invoke(tab)
                    }
                    performClick()
                }
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
        }
        return super.onTouchEvent(ev)
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    override fun onDetachedFromWindow() {
        lensXSpring.cancel()
        liftSpring.cancel()
        velocityTracker?.recycle()
        velocityTracker = null
        super.onDetachedFromWindow()
    }
}
