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
import android.view.View
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Checkable
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import com.dotmelo.music.R
import kotlin.math.abs

/**
 * Interactive iOS 26-inspired Liquid Glass Switch:
 * - Supports both tap toggling and continuous finger drag
 * - Optical glass thumb with upper specular rim that stretches slightly while pressed/dragged
 * - ~300ms interruptible damped spring slide between off and on states
 */
class LiquidGlassSwitch @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr), Checkable {

    private val dp = resources.displayMetrics.density
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

    private var theme: MusicTheme = MusicThemeManager.current(context)
    private var checkedState = false
    private var thumbFrac = 0f
    private var stretchFrac = 0f
    private var onCheckedListener: ((LiquidGlassSwitch, Boolean) -> Unit)? = null

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val trackRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val thumbBodyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val thumbRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val thumbSpecularPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val trackRect = RectF()
    private val thumbRect = RectF()

    private val slideSpring = LiquidSpring.FloatSpringDriver(context, 0f, LiquidSpring.SPEC_TOGGLE) { v, _ ->
        thumbFrac = v.coerceIn(-0.08f, 1.08f)
        invalidate()
    }
    private val pressSpring = LiquidSpring.FloatSpringDriver(context, 0f, LiquidSpring.SPEC_PRESS) { p, _ ->
        stretchFrac = p.coerceIn(0f, 1.2f)
        invalidate()
    }

    private var downX = 0f
    private var dragging = false
    private var startFrac = 0f

    init {
        isClickable = true
        isFocusable = true
    }

    fun applyTheme(newTheme: MusicTheme) {
        theme = newTheme
        invalidate()
    }

    fun setOnCheckedChangedListener(listener: (LiquidGlassSwitch, Boolean) -> Unit) {
        onCheckedListener = listener
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val desiredW = (54 * dp).toInt()
        val desiredH = (32 * dp).toInt()
        setMeasuredDimension(
            resolveSize(desiredW, widthMeasureSpec),
            resolveSize(desiredH, heightMeasureSpec)
        )
    }

    override fun isChecked(): Boolean = checkedState

    override fun setChecked(checked: Boolean) {
        setCheckedInternal(checked, animate = true, notify = false)
    }

    fun setCheckedImmediate(checked: Boolean) {
        setCheckedInternal(checked, animate = false, notify = false)
    }

    override fun toggle() {
        setCheckedInternal(!checkedState, animate = true, notify = true)
    }

    private fun setCheckedInternal(checked: Boolean, animate: Boolean, notify: Boolean) {
        val changed = checkedState != checked
        checkedState = checked
        val target = if (checked) 1f else 0f
        if (animate) slideSpring.animateTo(target) else slideSpring.snapTo(target)
        if (changed && notify) {
            MusicHaptics.confirm(this)
            onCheckedListener?.invoke(this, checkedState)
        }
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 4f || h <= 4f) return
        val pad = 1.5f * dp
        trackRect.set(pad, pad, w - pad, h - pad)
        val r = trackRect.height() * 0.5f

        val clampedFrac = thumbFrac.coerceIn(0f, 1f)
        val offBg = if (theme.isLight) Color.parseColor("#3364748B") else Color.parseColor("#42FFFFFF")
        val onBg = theme.accentColor
        trackPaint.color = ColorUtils.blendARGB(offBg, onBg, clampedFrac)
        canvas.drawRoundRect(trackRect, r, r, trackPaint)

        trackRimPaint.strokeWidth = 1f * dp
        trackRimPaint.color = ColorUtils.setAlphaComponent(
            if (theme.isLight) Color.WHITE else Color.WHITE,
            if (checkedState) 90 else 65
        )
        canvas.drawRoundRect(trackRect, r, r, trackRimPaint)

        // Optical Liquid Glass Thumb that stretches horizontally while held/dragged
        val margin = 3.2f * dp
        val baseDia = trackRect.height() - margin * 2f
        val extraStretchW = baseDia * 0.28f * stretchFrac
        val thumbW = baseDia + extraStretchW
        val travel = (trackRect.width() - margin * 2f - thumbW).coerceAtLeast(0f)
        val left = trackRect.left + margin + travel * clampedFrac
        thumbRect.set(left, trackRect.top + margin, left + thumbW, trackRect.bottom - margin)
        val thumbR = thumbRect.height() * 0.5f

        // Subtle thumb shadow
        thumbBodyPaint.color = Color.parseColor("#26000000")
        canvas.drawRoundRect(
            thumbRect.left, thumbRect.top + 1.4f * dp, thumbRect.right, thumbRect.bottom + 1.4f * dp,
            thumbR, thumbR, thumbBodyPaint
        )

        // Crisp translucent optical glass thumb fill (more luminous when stretched)
        val glassAlpha = (242 - (stretchFrac * 38f)).toInt().coerceIn(185, 250)
        thumbBodyPaint.color = ColorUtils.setAlphaComponent(Color.WHITE, glassAlpha)
        canvas.drawRoundRect(thumbRect, thumbR, thumbR, thumbBodyPaint)

        // Upper-left bright optical highlight on thumb
        thumbSpecularPaint.color = ColorUtils.setAlphaComponent(Color.WHITE, 145)
        canvas.drawCircle(
            thumbRect.left + thumbRect.width() * 0.34f,
            thumbRect.top + thumbRect.height() * 0.32f,
            thumbRect.height() * 0.22f,
            thumbSpecularPaint
        )

        thumbRimPaint.strokeWidth = 1f * dp
        thumbRimPaint.color = if (stretchFrac > 0.1f) {
            ColorUtils.blendARGB(Color.WHITE, Color.parseColor("#38BDF8"), 0.32f)
        } else {
            ColorUtils.setAlphaComponent(Color.parseColor("#0F172A"), 24)
        }
        canvas.drawRoundRect(thumbRect, thumbR, thumbR, thumbRimPaint)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(ev: MotionEvent): Boolean {
        val w = width.toFloat().coerceAtLeast(1f)
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                downX = ev.x
                dragging = false
                startFrac = if (checkedState) 1f else 0f
                pressSpring.animateTo(1f)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = ev.x - downX
                if (!dragging && abs(dx) > touchSlop * 0.4f) {
                    dragging = true
                }
                if (dragging) {
                    val f = (startFrac + dx / (w * 0.55f)).coerceIn(0f, 1f)
                    slideSpring.snapTo(f)
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                pressSpring.animateTo(0f)
                parent?.requestDisallowInterceptTouchEvent(false)
                if (ev.actionMasked == MotionEvent.ACTION_UP) {
                    val next = if (dragging) thumbFrac >= 0.5f else !checkedState
                    setCheckedInternal(next, animate = true, notify = true)
                    performClick()
                } else {
                    slideSpring.animateTo(if (checkedState) 1f else 0f)
                }
                dragging = false
                return true
            }
        }
        return super.onTouchEvent(ev)
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.className = "android.widget.Switch"
        info.isCheckable = true
        info.isChecked = checkedState
    }

    override fun onDetachedFromWindow() {
        slideSpring.cancel()
        pressSpring.cancel()
        super.onDetachedFromWindow()
    }
}

/**
 * Optional Floating Compact Liquid Glass Status Pill showing real ongoing downloads or live Party room status.
 * Morphs cleanly via interruptible spring between compact badge and compact detail card.
 */
class LiquidGlassStatusPill @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    private val dp = resources.displayMetrics.density
    private var expanded = false
    private var theme: MusicTheme = MusicThemeManager.current(context)
    private var glassBg: LiquidGlassDrawable? = null

    private val contentCol: LinearLayout
    private val headerRow: LinearLayout
    private val dotView: View
    private val statusLabel: TextView
    private val chevronTv: TextView
    private val detailBox: LinearLayout
    private val detailSub: TextView
    private val actionBtn: TextView

    private var onActionClick: (() -> Unit)? = null

    private val expandSpring = LiquidSpring.FloatSpringDriver(context, 0f, LiquidSpring.SPEC_MENU) { f, _ ->
        val c = f.coerceIn(0f, 1.05f)
        detailBox.alpha = c.coerceIn(0f, 1f)
        detailBox.visibility = if (c > 0.04f) View.VISIBLE else View.GONE
        detailBox.scaleY = c.coerceIn(0.4f, 1f)
        chevronTv.rotation = c * 180f
    }

    init {
        visibility = View.GONE
        elevation = 16f * dp

        contentCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((12 * dp).toInt(), (7 * dp).toInt(), (12 * dp).toInt(), (7 * dp).toInt())
        }

        headerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        dotView = View(context).apply {
            layoutParams = LinearLayout.LayoutParams((7 * dp).toInt(), (7 * dp).toInt()).apply {
                marginEnd = (7 * dp).toInt()
            }
        }
        statusLabel = TextView(context).apply {
            textSize = 11.5f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTypeface(null, android.graphics.Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        chevronTv = TextView(context).apply {
            text = "▾"
            textSize = 11f
            setPadding((6 * dp).toInt(), 0, 0, 0)
        }
        headerRow.addView(dotView)
        headerRow.addView(statusLabel)
        headerRow.addView(chevronTv)
        contentCol.addView(headerRow)

        detailBox = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(0, (6 * dp).toInt(), 0, (2 * dp).toInt())
        }
        detailSub = TextView(context).apply {
            textSize = 11f
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        actionBtn = TextView(context).apply {
            textSize = 11.5f
            setTypeface(null, android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding((12 * dp).toInt(), (6 * dp).toInt(), (12 * dp).toInt(), (6 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = (7 * dp).toInt() }
            setOnClickListener {
                MusicHaptics.confirm(it)
                setExpanded(false)
                onActionClick?.invoke()
            }
        }
        detailBox.addView(detailSub)
        detailBox.addView(actionBtn)
        contentCol.addView(detailBox)
        addView(contentCol)

        LiquidSpring.attachGlassTouchPhysics(this, pressScale = 0.96f) {
            MusicHaptics.tick(this)
            setExpanded(!expanded)
        }
    }

    fun applyTheme(newTheme: MusicTheme) {
        theme = newTheme
        val reducedTransp = MusicThemeManager.isReducedTransparency(context)
        glassBg = LiquidGlassDrawable(
            theme = newTheme,
            radiusDp = 20f,
            density = dp,
            highlighted = false,
            variant = GlassVariant.PILL,
            reducedTransparency = reducedTransp
        )
        background = glassBg
        statusLabel.setTextColor(newTheme.primaryTextColor)
        chevronTv.setTextColor(newTheme.mutedTextColor)
        detailSub.setTextColor(newTheme.mutedTextColor)
        actionBtn.background = MusicThemeManager.ctaDrawable(newTheme, 12f, dp)
        actionBtn.setTextColor(MusicThemeManager.ctaTextColor(newTheme))
    }

    fun setState(
        visible: Boolean,
        dotColor: Int,
        compactText: String,
        detailText: String,
        actionLabel: String,
        onAction: () -> Unit
    ) {
        if (!visible) {
            visibility = View.GONE
            expanded = false
            expandSpring.snapTo(0f)
            return
        }
        visibility = View.VISIBLE
        dotView.background = android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.OVAL
            setColor(dotColor)
        }
        statusLabel.text = compactText
        detailSub.text = detailText
        actionBtn.text = actionLabel
        onActionClick = onAction
    }

    private fun setExpanded(expand: Boolean) {
        expanded = expand
        expandSpring.animateTo(if (expand) 1f else 0f)
    }

    override fun onDetachedFromWindow() {
        expandSpring.cancel()
        super.onDetachedFromWindow()
    }
}
