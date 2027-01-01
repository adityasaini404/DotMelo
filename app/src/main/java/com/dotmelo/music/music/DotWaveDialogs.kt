package com.dotmelo.music.music

import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.view.animation.OvershootInterpolator
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.core.widget.NestedScrollView
import com.dotmelo.music.R
import kotlinx.coroutines.launch
import kotlin.math.cos
import kotlin.math.sin

object DotWaveDialogs {

    data class ChoiceOption(
        val id: String,
        val title: String,
        val subtitle: String = "",
        val badge: String = ""
    )

    private fun createStyledDialog(
        ctx: Context,
        theme: MusicTheme,
        cancelable: Boolean = true,
        variant: GlassVariant = GlassVariant.DIALOG
    ): Pair<Dialog, LinearLayout> {
        val dp = ctx.resources.displayMetrics.density
        val redTrans = MusicThemeManager.isReducedTransparency(ctx)
        val dialog = Dialog(ctx)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setCancelable(cancelable)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setDimAmount(if (theme.isLight) 0.44f else 0.64f)
            setGravity(Gravity.CENTER)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }

        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            elevation = 16f * dp
            setPadding((20 * dp).toInt(), (18 * dp).toInt(), (20 * dp).toInt(), (18 * dp).toInt())
            background = when {
                theme.isNothingMono -> DotGridCardDrawable(theme.surfaceColor, theme.strokeColor, theme.primaryTextColor, 22f, dp)
                theme.isGlass -> LiquidGlassDrawable(theme, 26f, dp, highlighted = false, variant = variant, reducedTransparency = redTrans)
                theme.uiArchitecture == "material_you" -> GradientDrawable().apply {
                    setColor(ColorUtils.blendARGB(theme.surfaceColor, theme.elevatedColor, 0.38f))
                    cornerRadius = 28f * dp
                    setStroke((1.1f * dp).toInt().coerceAtLeast(1), ColorUtils.setAlphaComponent(theme.strokeColor, 130))
                }
                else -> MusicThemeManager.cardDrawable(theme, 24f, dp, highlighted = false)
            }
        }
        return dialog to card
    }

    private fun finalizeAndShow(
        dialog: Dialog,
        card: LinearLayout,
        ctx: Context,
        anchorView: View? = null
    ) {
        val dm = ctx.resources.displayMetrics
        val dp = dm.density
        val maxCardW = minOf((dm.widthPixels - (32 * dp)).toInt().coerceAtLeast(240), (430 * dp).toInt())
        val wrapper = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding((16 * dp).toInt(), (18 * dp).toInt(), (16 * dp).toInt(), (18 * dp).toInt())
            addView(card, LinearLayout.LayoutParams(
                maxCardW,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ))
        }
        dialog.setContentView(wrapper)
        dialog.window?.setLayout(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        if (MusicThemeManager.isReducedMotion(ctx)) {
            dialog.show()
            return
        }
        var startDx = 0f
        var startDy = 18f * dp
        var startScale = 0.90f
        if (anchorView != null && anchorView.isAttachedToWindow) {
            val loc = IntArray(2)
            anchorView.getLocationOnScreen(loc)
            val anchorCx = loc[0] + anchorView.width * 0.5f
            val anchorCy = loc[1] + anchorView.height * 0.5f
            startDx = ((anchorCx - dm.widthPixels * 0.5f) * 0.55f).coerceIn(-dm.widthPixels * 0.35f, dm.widthPixels * 0.35f)
            startDy = ((anchorCy - dm.heightPixels * 0.5f) * 0.45f).coerceIn(-dm.heightPixels * 0.32f, dm.heightPixels * 0.32f)
            startScale = 0.78f
        }
        card.alpha = 0f
        card.scaleX = startScale
        card.scaleY = startScale
        card.translationX = startDx
        card.translationY = startDy
        dialog.show()
        val entrySpring = LiquidSpring.FloatSpringDriver(ctx, 0f, LiquidSpring.SPEC_MENU) { p, _ ->
            val t = p.coerceIn(0f, 1.15f)
            card.alpha = t.coerceIn(0f, 1f)
            val sc = startScale + (1f - startScale) * t
            card.scaleX = sc
            card.scaleY = sc
            card.translationX = startDx * (1f - t)
            card.translationY = startDy * (1f - t)
        }
        card.post {
            entrySpring.animateTo(1f)
            val activeTheme = MusicThemeManager.current(ctx)
            if (activeTheme.isGlass && !MusicThemeManager.isReducedTransparency(ctx)) {
                LiquidGlassSystem.applyOpticalEdgeRefraction(card, 26f * dp, true, 1.8f * dp)
            }
        }
    }

    /**
     * Reusable spring entry + elastic overscroll resistance helper for glass BottomSheetDialogs.
     */
    fun attachGlassSheetPhysics(
        dialog: com.google.android.material.bottomsheet.BottomSheetDialog,
        sheetContent: View,
        ctx: Context
    ) {
        val dp = ctx.resources.displayMetrics.density
        dialog.setOnShowListener {
            val sheet = dialog.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
            sheet?.setBackgroundColor(Color.TRANSPARENT)
            if (sheet != null) {
                runCatching {
                    val beh = com.google.android.material.bottomsheet.BottomSheetBehavior.from(sheet)
                    beh.skipCollapsed = true
                    beh.state = com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
                }
            }
            if (!MusicThemeManager.isReducedMotion(ctx)) {
                val startY = 48f * dp
                sheetContent.alpha = 0f
                sheetContent.translationY = startY
                sheetContent.scaleX = 0.96f
                sheetContent.scaleY = 0.96f
                val spring = LiquidSpring.FloatSpringDriver(ctx, 0f, LiquidSpring.SPEC_SHEET) { p, _ ->
                    val c = p.coerceIn(0f, 1.08f)
                    sheetContent.alpha = c.coerceIn(0f, 1f)
                    sheetContent.translationY = startY * (1f - c)
                    val s = 0.96f + 0.04f * c
                    sheetContent.scaleX = s
                    sheetContent.scaleY = s
                }
                sheetContent.post { spring.animateTo(1f) }
            }
            val activeTheme = MusicThemeManager.current(ctx)
            if (activeTheme.isGlass && !MusicThemeManager.isReducedTransparency(ctx)) {
                sheetContent.post {
                    LiquidGlassSystem.applyOpticalEdgeRefraction(sheetContent, 26f * dp, true, 1.8f * dp)
                }
            }
        }
    }

    fun showSingleChoiceDialog(
        ctx: Context,
        title: String,
        subtitle: String = "",
        options: List<ChoiceOption>,
        selectedId: String,
        cancelable: Boolean = true,
        onSelect: (ChoiceOption) -> Unit
    ) {
        val theme = MusicThemeManager.current(ctx)
        val dp = ctx.resources.displayMetrics.density
        val (dialog, card) = createStyledDialog(ctx, theme, cancelable)

        card.addView(TextView(ctx).apply {
            text = title
            textSize = 17.5f
            typeface = if (theme.isNothingMono) Typeface.MONOSPACE else Typeface.DEFAULT_BOLD
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(theme.primaryTextColor)
        })
        if (subtitle.isNotBlank()) {
            card.addView(TextView(ctx).apply {
                text = subtitle
                textSize = 12f
                setTextColor(theme.mutedTextColor)
                setPadding(0, (4 * dp).toInt(), 0, (12 * dp).toInt())
            })
        } else {
            card.addView(View(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(1, (10 * dp).toInt())
            })
        }

        val listCol = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        options.forEach { opt ->
            val isSel = opt.id == selectedId
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding((14 * dp).toInt(), (11 * dp).toInt(), (14 * dp).toInt(), (11 * dp).toInt())
                background = if (isSel) {
                    MusicThemeManager.pillDrawable(
                        ColorUtils.setAlphaComponent(theme.accentColor, if (theme.isLight) 26 else 40),
                        theme.accentColor,
                        14f,
                        dp
                    )
                } else {
                    MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 14f, dp)
                }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (8 * dp).toInt() }
                setOnClickListener {
                    MusicHaptics.confirm(it)
                    dialog.dismiss()
                    onSelect(opt)
                }
            }
            val dot = View(ctx).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(if (isSel) theme.accentColor else ColorUtils.setAlphaComponent(theme.mutedTextColor, 90))
                }
                layoutParams = LinearLayout.LayoutParams((10 * dp).toInt(), (10 * dp).toInt()).apply {
                    marginEnd = (12 * dp).toInt()
                }
            }
            val textCol = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            textCol.addView(TextView(ctx).apply {
                text = opt.title
                textSize = 14f
                setTypeface(null, Typeface.BOLD)
                setTextColor(if (isSel) theme.accentColor else theme.primaryTextColor)
            })
            if (opt.subtitle.isNotBlank()) {
                textCol.addView(TextView(ctx).apply {
                    text = opt.subtitle
                    textSize = 11.5f
                    setTextColor(theme.mutedTextColor)
                })
            }
            row.addView(dot)
            row.addView(textCol)
            if (opt.badge.isNotBlank() || isSel) {
                row.addView(TextView(ctx).apply {
                    text = if (isSel) "✓ ACTIVE" else opt.badge
                    textSize = 10f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(if (isSel) theme.accentColor else theme.mutedTextColor)
                })
            }
            listCol.addView(row)
        }

        val scroll = NestedScrollView(ctx).apply {
            isNestedScrollingEnabled = true
            isVerticalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                if (options.size > 6) height = (360 * dp).toInt()
            }
            addView(listCol)
        }
        card.addView(scroll)

        if (cancelable) {
            card.addView(TextView(ctx).apply {
                text = "Close"
                textSize = 13f
                gravity = Gravity.CENTER
                setTypeface(null, Typeface.BOLD)
                setTextColor(theme.mutedTextColor)
                background = MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 14f, dp)
                setPadding(0, (10 * dp).toInt(), 0, (10 * dp).toInt())
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = (6 * dp).toInt() }
                setOnClickListener {
                    MusicHaptics.tick(it)
                    dialog.dismiss()
                }
            })
        }

        finalizeAndShow(dialog, card, ctx)
    }

    fun showMultiChoiceDialog(
        ctx: Context,
        title: String,
        subtitle: String = "",
        options: List<ChoiceOption>,
        selectedIds: Set<String>,
        cancelable: Boolean = true,
        onConfirm: (Set<String>) -> Unit
    ) {
        val theme = MusicThemeManager.current(ctx)
        val dp = ctx.resources.displayMetrics.density
        val (dialog, card) = createStyledDialog(ctx, theme, cancelable)
        val picked = selectedIds.toMutableSet()

        card.addView(TextView(ctx).apply {
            text = title
            textSize = 17.5f
            typeface = if (theme.isNothingMono) Typeface.MONOSPACE else Typeface.DEFAULT_BOLD
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(theme.primaryTextColor)
        })
        if (subtitle.isNotBlank()) {
            card.addView(TextView(ctx).apply {
                text = subtitle
                textSize = 12f
                setTextColor(theme.mutedTextColor)
                setPadding(0, (4 * dp).toInt(), 0, (12 * dp).toInt())
            })
        } else {
            card.addView(View(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(1, (10 * dp).toInt())
            })
        }

        val listCol = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        fun rebuildRows() {
            listCol.removeAllViews()
            options.forEach { opt ->
                val isSel = picked.contains(opt.id)
                val row = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding((14 * dp).toInt(), (11 * dp).toInt(), (14 * dp).toInt(), (11 * dp).toInt())
                    background = if (isSel) {
                        MusicThemeManager.pillDrawable(
                            ColorUtils.setAlphaComponent(theme.accentColor, if (theme.isLight) 26 else 40),
                            theme.accentColor,
                            14f,
                            dp
                        )
                    } else {
                        MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 14f, dp)
                    }
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = (8 * dp).toInt() }
                    setOnClickListener {
                        MusicHaptics.tick(it)
                        if (opt.id == "all") {
                            picked.clear()
                            picked.add("all")
                        } else {
                            picked.remove("all")
                            if (picked.contains(opt.id)) picked.remove(opt.id) else picked.add(opt.id)
                            if (picked.isEmpty()) picked.add("all")
                        }
                        rebuildRows()
                    }
                }
                val dot = View(ctx).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(if (isSel) theme.accentColor else ColorUtils.setAlphaComponent(theme.mutedTextColor, 90))
                    }
                    layoutParams = LinearLayout.LayoutParams((10 * dp).toInt(), (10 * dp).toInt()).apply {
                        marginEnd = (12 * dp).toInt()
                    }
                }
                val textCol = LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                }
                textCol.addView(TextView(ctx).apply {
                    text = opt.title
                    textSize = 14f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(if (isSel) theme.accentColor else theme.primaryTextColor)
                })
                if (opt.subtitle.isNotBlank()) {
                    textCol.addView(TextView(ctx).apply {
                        text = opt.subtitle
                        textSize = 11.5f
                        setTextColor(theme.mutedTextColor)
                    })
                }
                row.addView(dot)
                row.addView(textCol)
                row.addView(TextView(ctx).apply {
                    text = if (isSel) "✓" else ""
                    textSize = 14f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(theme.accentColor)
                })
                listCol.addView(row)
            }
        }
        rebuildRows()

        val scroll = NestedScrollView(ctx).apply {
            isNestedScrollingEnabled = true
            isVerticalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                if (options.size > 6) height = (340 * dp).toInt()
            }
            addView(listCol)
        }
        card.addView(scroll)

        card.addView(TextView(ctx).apply {
            text = "Confirm Selection"
            textSize = 13.5f
            gravity = Gravity.CENTER
            setTypeface(null, Typeface.BOLD)
            setTextColor(MusicThemeManager.ctaTextColor(theme))
            background = MusicThemeManager.ctaDrawable(theme, 14f, dp)
            setPadding(0, (11 * dp).toInt(), 0, (11 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = (8 * dp).toInt() }
            setOnClickListener {
                MusicHaptics.confirm(it)
                dialog.dismiss()
                onConfirm(picked.toSet())
            }
        })

        finalizeAndShow(dialog, card, ctx)
    }

    fun showTextInputDialog(
        ctx: Context,
        title: String,
        subtitle: String = "",
        hint: String,
        initialValue: String = "",
        positiveLabel: String = "Save",
        onConfirm: (String) -> Unit
    ) {
        val theme = MusicThemeManager.current(ctx)
        val dp = ctx.resources.displayMetrics.density
        val (dialog, card) = createStyledDialog(ctx, theme, cancelable = true)

        card.addView(TextView(ctx).apply {
            text = title
            textSize = 17f
            typeface = if (theme.isNothingMono) Typeface.MONOSPACE else Typeface.DEFAULT_BOLD
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(theme.primaryTextColor)
        })
        if (subtitle.isNotBlank()) {
            card.addView(TextView(ctx).apply {
                text = subtitle
                textSize = 12f
                setTextColor(theme.mutedTextColor)
                setPadding(0, (4 * dp).toInt(), 0, 0)
            })
        }

        val input = EditText(ctx).apply {
            setText(initialValue)
            this.hint = hint
            setHintTextColor(theme.mutedTextColor)
            setTextColor(theme.primaryTextColor)
            textSize = 14.5f
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
            background = MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 14f, dp)
            setPadding((14 * dp).toInt(), (12 * dp).toInt(), (14 * dp).toInt(), (12 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = (14 * dp).toInt()
                bottomMargin = (16 * dp).toInt()
            }
            setSelection(text?.length ?: 0)
        }
        card.addView(input)

        val btnRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
        }
        btnRow.addView(TextView(ctx).apply {
            text = "Cancel"
            textSize = 13f
            gravity = Gravity.CENTER
            setTypeface(null, Typeface.BOLD)
            setTextColor(theme.primaryTextColor)
            background = MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 14f, dp)
            setPadding((18 * dp).toInt(), (10 * dp).toInt(), (18 * dp).toInt(), (10 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = (10 * dp).toInt() }
            setOnClickListener {
                MusicHaptics.tick(it)
                dialog.dismiss()
            }
        })
        btnRow.addView(TextView(ctx).apply {
            text = positiveLabel
            textSize = 13f
            gravity = Gravity.CENTER
            setTypeface(null, Typeface.BOLD)
            setTextColor(MusicThemeManager.ctaTextColor(theme))
            background = MusicThemeManager.ctaDrawable(theme, 14f, dp)
            setPadding((20 * dp).toInt(), (10 * dp).toInt(), (20 * dp).toInt(), (10 * dp).toInt())
            setOnClickListener {
                val valStr = input.text?.toString()?.trim().orEmpty()
                if (valStr.isNotBlank()) {
                    MusicHaptics.confirm(it)
                    dialog.dismiss()
                    onConfirm(valStr)
                } else {
                    MusicHaptics.click(it)
                    input.error = "Required"
                }
            }
        })
        card.addView(btnRow)
        finalizeAndShow(dialog, card, ctx)
    }

    fun showConfirmDialog(
        ctx: Context,
        title: String,
        message: String,
        confirmLabel: String = "Confirm",
        isDestructive: Boolean = false,
        onConfirm: () -> Unit
    ) {
        val theme = MusicThemeManager.current(ctx)
        val dp = ctx.resources.displayMetrics.density
        val (dialog, card) = createStyledDialog(ctx, theme, cancelable = true)

        card.addView(TextView(ctx).apply {
            text = title
            textSize = 17f
            typeface = if (theme.isNothingMono) Typeface.MONOSPACE else Typeface.DEFAULT_BOLD
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(theme.primaryTextColor)
        })
        card.addView(TextView(ctx).apply {
            text = message
            textSize = 13f
            setTextColor(theme.mutedTextColor)
            setPadding(0, (8 * dp).toInt(), 0, (16 * dp).toInt())
        })

        val btnRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
        }
        btnRow.addView(TextView(ctx).apply {
            text = "Cancel"
            textSize = 13f
            gravity = Gravity.CENTER
            setTypeface(null, Typeface.BOLD)
            setTextColor(theme.primaryTextColor)
            background = MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 14f, dp)
            setPadding((18 * dp).toInt(), (10 * dp).toInt(), (18 * dp).toInt(), (10 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = (10 * dp).toInt() }
            setOnClickListener {
                MusicHaptics.tick(it)
                dialog.dismiss()
            }
        })
        val confirmBg = if (isDestructive) {
            MusicThemeManager.pillDrawable(Color.parseColor("#D71921"), Color.TRANSPARENT, 14f, dp)
        } else {
            MusicThemeManager.ctaDrawable(theme, 14f, dp)
        }
        btnRow.addView(TextView(ctx).apply {
            text = confirmLabel
            textSize = 13f
            gravity = Gravity.CENTER
            setTypeface(null, Typeface.BOLD)
            setTextColor(if (isDestructive) Color.WHITE else MusicThemeManager.ctaTextColor(theme))
            background = confirmBg
            setPadding((20 * dp).toInt(), (10 * dp).toInt(), (20 * dp).toInt(), (10 * dp).toInt())
            setOnClickListener {
                MusicHaptics.confirm(it)
                dialog.dismiss()
                onConfirm()
            }
        })
        card.addView(btnRow)
        finalizeAndShow(dialog, card, ctx)
    }

    fun showSongDetailsDialog(ctx: Context, track: MusicTrack, videoAvailable: Boolean) {
        val theme = MusicThemeManager.current(ctx)
        val dp = ctx.resources.displayMetrics.density
        val (dialog, card) = createStyledDialog(ctx, theme, cancelable = true)

        card.addView(TextView(ctx).apply {
            text = "SONG DETAILS"
            textSize = 11f
            letterSpacing = 0.08f
            typeface = Typeface.MONOSPACE
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(theme.accentColor)
        })
        card.addView(TextView(ctx).apply {
            text = track.title
            textSize = 17.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(theme.primaryTextColor)
            setPadding(0, (4 * dp).toInt(), 0, (12 * dp).toInt())
        })

        val rowsContainer = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        fun renderRows(singer: String, album: String, quality: String, duration: String, hasVid: Boolean) {
            rowsContainer.removeAllViews()
            val rows = listOf(
                "Singer / Artist" to singer.ifBlank { "Unknown Artist" },
                "Album / Movie" to album.ifBlank { "Single Track" },
                "Duration" to duration,
                "Audio Quality" to quality,
                "Music Video" to if (hasVid) "Available (HD)" else "Audio Only"
            )
            rows.forEach { (k, v) ->
                val row = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding((12 * dp).toInt(), (9 * dp).toInt(), (12 * dp).toInt(), (9 * dp).toInt())
                    background = MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 12f, dp)
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = (7 * dp).toInt() }
                }
                row.addView(TextView(ctx).apply {
                    text = k
                    textSize = 12f
                    setTextColor(theme.mutedTextColor)
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.42f)
                })
                row.addView(TextView(ctx).apply {
                    text = v
                    textSize = 12.5f
                    gravity = Gravity.END
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(theme.primaryTextColor)
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.58f)
                })
                rowsContainer.addView(row)
            }
        }

        val initialDuration = if (track.durationSec > 0) track.formattedDuration() else "Auto"
        val initialQuality = if (track.bitrateKbps > 0) "${track.bitrateKbps} kbps HD" else "320 kbps HD"
        renderRows(track.artist, track.album, initialQuality, initialDuration, videoAvailable || track.youtubeUrl.isNotBlank())
        card.addView(rowsContainer)

        val quickRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = (8 * dp).toInt() }
        }
        val artistBtn = TextView(ctx).apply {
            text = "Artist Profile"
            textSize = 12.5f
            gravity = Gravity.CENTER
            setTypeface(null, Typeface.BOLD)
            setTextColor(theme.primaryTextColor)
            background = MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 14f, dp)
            setPadding(0, (10 * dp).toInt(), 0, (10 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = (8 * dp).toInt()
            }
            setOnClickListener {
                MusicHaptics.tick(it)
                dialog.dismiss()
                ArtistProfileActivity.launchByName(ctx, track.artist, track.imageUrl)
            }
        }
        val dnaBtn = TextView(ctx).apply {
            text = "Song DNA ✦"
            textSize = 12.5f
            gravity = Gravity.CENTER
            setTypeface(null, Typeface.BOLD)
            setTextColor(theme.accentColor)
            background = MusicThemeManager.pillDrawable(
                ColorUtils.setAlphaComponent(theme.accentColor, 28),
                theme.accentColor,
                14f,
                dp
            )
            setPadding(0, (10 * dp).toInt(), 0, (10 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener {
                MusicHaptics.confirm(it)
                dialog.dismiss()
                showSongDnaDialog(ctx, track)
            }
        }
        quickRow.addView(artistBtn)
        quickRow.addView(dnaBtn)
        card.addView(quickRow)

        card.addView(TextView(ctx).apply {
            text = "Done"
            textSize = 13.5f
            gravity = Gravity.CENTER
            setTypeface(null, Typeface.BOLD)
            setTextColor(MusicThemeManager.ctaTextColor(theme))
            background = MusicThemeManager.ctaDrawable(theme, 14f, dp)
            setPadding(0, (11 * dp).toInt(), 0, (11 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = (8 * dp).toInt() }
            setOnClickListener {
                MusicHaptics.tick(it)
                dialog.dismiss()
            }
        })
        finalizeAndShow(dialog, card, ctx)

        if (track.album.isBlank() || track.album.equals("Single", true) || track.album.equals("Spotify", true)) {
            val mainHandler = Handler(Looper.getMainLooper())
            Thread {
                val enriched = kotlinx.coroutines.runBlocking {
                    val sp = if (track.id.startsWith("sp_")) SpotifySource.fetchTrackById(track.id) else null
                    val jio = MusicRepository.searchJioSaavnMatch(track.title, track.artist)
                    val am = MusicRepository.searchTracks("${track.title} ${track.artist}", 1, MusicSourceFilter.APPLE_MUSIC).firstOrNull()
                    val bestAlbum = listOfNotNull(jio?.album, am?.album, sp?.album, track.album)
                        .firstOrNull { it.isNotBlank() && !it.equals("Spotify", true) && !it.equals("Single", true) }
                        ?: track.album
                    val bestArtist = listOfNotNull(jio?.artist, sp?.artist, am?.artist, track.artist)
                        .firstOrNull { it.isNotBlank() && !it.equals("Spotify Artist", true) }
                        ?: track.artist
                    val bestDur = (jio?.durationSec ?: track.durationSec).let {
                        if (it > 0) String.format("%d:%02d", it / 60, it % 60) else initialDuration
                    }
                    Triple(bestArtist, bestAlbum, bestDur)
                }
                    mainHandler.post {
                        if (dialog.isShowing) {
                            renderRows(enriched.first, enriched.second, initialQuality, enriched.third, videoAvailable || track.youtubeUrl.isNotBlank())
                        }
                    }
                }.start()
            }
        }

    fun showSongDnaDialog(ctx: Context, track: MusicTrack) {
        val theme = MusicThemeManager.current(ctx)
        val dp = ctx.resources.displayMetrics.density
        val (dialog, card) = createStyledDialog(ctx, theme, cancelable = true)

        card.addView(TextView(ctx).apply {
            text = "SONG DNA • BACKSTORY & BIO"
            textSize = 10.5f
            letterSpacing = 0.08f
            typeface = Typeface.MONOSPACE
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(theme.accentColor)
        })
        card.addView(TextView(ctx).apply {
            text = track.title
            textSize = 18f
            setTypeface(null, Typeface.BOLD)
            setTextColor(theme.primaryTextColor)
            setPadding(0, (4 * dp).toInt(), 0, (2 * dp).toInt())
        })
        card.addView(TextView(ctx).apply {
            text = listOf(track.artist, track.album.takeIf { it.isNotBlank() }).filterNotNull().joinToString(" • ")
            textSize = 12.5f
            setTextColor(theme.mutedTextColor)
            setPadding(0, 0, 0, (12 * dp).toInt())
        })

        val scroll = NestedScrollView(ctx).apply {
            isNestedScrollingEnabled = true
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (280 * dp).toInt()
            )
        }
        val body = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val statusTv = TextView(ctx).apply {
            text = "Analyzing Song DNA from Wikipedia & catalogs..."
            textSize = 13f
            setTextColor(theme.mutedTextColor)
        }
        body.addView(statusTv)
        scroll.addView(body)
        card.addView(scroll)

        val btnRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = (12 * dp).toInt() }
        }
        btnRow.addView(TextView(ctx).apply {
            text = "Open Artist"
            textSize = 13f
            gravity = Gravity.CENTER
            setTypeface(null, Typeface.BOLD)
            setTextColor(theme.primaryTextColor)
            background = MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 14f, dp)
            setPadding(0, (11 * dp).toInt(), 0, (11 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = (8 * dp).toInt() }
            setOnClickListener {
                MusicHaptics.tick(it)
                dialog.dismiss()
                ArtistProfileActivity.launchByName(ctx, track.artist, track.imageUrl)
            }
        })
        btnRow.addView(TextView(ctx).apply {
            text = "Done"
            textSize = 13f
            gravity = Gravity.CENTER
            setTypeface(null, Typeface.BOLD)
            setTextColor(MusicThemeManager.ctaTextColor(theme))
            background = MusicThemeManager.ctaDrawable(theme, 14f, dp)
            setPadding(0, (11 * dp).toInt(), 0, (11 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener {
                MusicHaptics.tick(it)
                dialog.dismiss()
            }
        })
        card.addView(btnRow)
        finalizeAndShow(dialog, card, ctx)

        val mainHandler = Handler(Looper.getMainLooper())
        Thread {
            val dna = kotlinx.coroutines.runBlocking { SongDnaHelper.fetchSongDna(track) }
            mainHandler.post {
                if (!dialog.isShowing) return@post
                body.removeAllViews()
                if (dna.songStory.isNotBlank()) {
                    body.addView(TextView(ctx).apply {
                        text = dna.songStoryTitle.uppercase()
                        textSize = 10.5f
                        letterSpacing = 0.06f
                        typeface = Typeface.MONOSPACE
                        setTypeface(typeface, Typeface.BOLD)
                        setTextColor(theme.accentColor)
                    })
                    body.addView(TextView(ctx).apply {
                        text = dna.songStory
                        textSize = 13f
                        setTextColor(theme.primaryTextColor)
                        setLineSpacing(4f, 1.05f)
                        setPadding(0, (4 * dp).toInt(), 0, (12 * dp).toInt())
                    })
                }
                if (dna.artistBio.isNotBlank()) {
                    body.addView(TextView(ctx).apply {
                        text = "ABOUT ${dna.artistName.uppercase()}"
                        textSize = 10.5f
                        letterSpacing = 0.06f
                        typeface = Typeface.MONOSPACE
                        setTypeface(typeface, Typeface.BOLD)
                        setTextColor(theme.accentColor)
                    })
                    body.addView(TextView(ctx).apply {
                        text = dna.artistBio
                        textSize = 13f
                        setTextColor(theme.primaryTextColor)
                        setLineSpacing(4f, 1.05f)
                        setPadding(0, (4 * dp).toInt(), 0, (8 * dp).toInt())
                    })
                }
                if (dna.songStory.isBlank() && dna.artistBio.isBlank()) {
                    body.addView(TextView(ctx).apply {
                        text = "No Wikipedia story found for \"${track.title}\". Tap Open Artist below to explore ${track.artist}'s full discography & top tracks."
                        textSize = 13f
                        setTextColor(theme.mutedTextColor)
                    })
                }
            }
        }.start()
    }

    fun showListeningStatsDialog(ctx: Context) {
        val theme = MusicThemeManager.current(ctx)
        val dp = ctx.resources.displayMetrics.density
        val stats = MusicLibraryStore.getListeningStats(ctx)
        val (dialog, card) = createStyledDialog(ctx, theme, cancelable = true)

        card.addView(TextView(ctx).apply {
            text = "LISTENING STATS • RECAP"
            textSize = 10.5f
            letterSpacing = 0.08f
            typeface = Typeface.MONOSPACE
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(theme.accentColor)
        })
        card.addView(TextView(ctx).apply {
            text = "Your DotMelo Wrapped"
            textSize = 18f
            setTypeface(null, Typeface.BOLD)
            setTextColor(theme.primaryTextColor)
            setPadding(0, (2 * dp).toInt(), 0, (12 * dp).toInt())
        })

        val kpiRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (12 * dp).toInt() }
        }
        fun addKpi(value: String, label: String, marginEndDp: Int = 8) {
            val box = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                background = MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 16f, dp)
                setPadding((10 * dp).toInt(), (12 * dp).toInt(), (10 * dp).toInt(), (12 * dp).toInt())
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (marginEndDp > 0) marginEnd = (marginEndDp * dp).toInt()
                }
            }
            box.addView(TextView(ctx).apply {
                text = value
                textSize = 19f
                setTypeface(null, Typeface.BOLD)
                setTextColor(theme.accentColor)
            })
            box.addView(TextView(ctx).apply {
                text = label
                textSize = 11f
                setTextColor(theme.mutedTextColor)
            })
            kpiRow.addView(box)
        }
        addKpi("${stats.totalPlays}", "Tracks Played")
        val timeText = if (stats.totalMinutes >= 60) "${stats.totalMinutes / 60}h ${stats.totalMinutes % 60}m" else "${stats.totalMinutes}m"
        addKpi(timeText, "Time Listened", marginEndDp = 0)
        card.addView(kpiRow)

        val scroll = NestedScrollView(ctx).apply {
            isNestedScrollingEnabled = true
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (230 * dp).toInt()
            )
        }
        val listCol = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        if (stats.topArtists.isNotEmpty()) {
            listCol.addView(TextView(ctx).apply {
                text = "TOP ARTISTS (TAP TO OPEN)"
                textSize = 10.5f
                typeface = Typeface.MONOSPACE
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(theme.mutedTextColor)
                setPadding(0, 0, 0, (6 * dp).toInt())
            })
            stats.topArtists.forEach { (artName, cnt) ->
                listCol.addView(TextView(ctx).apply {
                    text = "$artName  •  $cnt plays"
                    textSize = 13f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(theme.primaryTextColor)
                    background = MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 12f, dp)
                    setPadding((12 * dp).toInt(), (9 * dp).toInt(), (12 * dp).toInt(), (9 * dp).toInt())
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = (6 * dp).toInt()
                    }
                    setOnClickListener {
                        MusicHaptics.tick(it)
                        dialog.dismiss()
                        ArtistProfileActivity.launchByName(ctx, artName)
                    }
                })
            }
        }
        if (stats.topTracks.isNotEmpty()) {
            listCol.addView(TextView(ctx).apply {
                text = "MOST REPLAYED TRACKS"
                textSize = 10.5f
                typeface = Typeface.MONOSPACE
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(theme.mutedTextColor)
                setPadding(0, (6 * dp).toInt(), 0, (6 * dp).toInt())
            })
            stats.topTracks.forEach { (tName, cnt) ->
                listCol.addView(TextView(ctx).apply {
                    text = "$tName  ($cnt×)"
                    textSize = 12.5f
                    setTextColor(theme.primaryTextColor)
                    setPadding((4 * dp).toInt(), (4 * dp).toInt(), (4 * dp).toInt(), (4 * dp).toInt())
                })
            }
        }
        if (stats.totalPlays == 0) {
            listCol.addView(TextView(ctx).apply {
                text = "Start playing music to build your on-device Listening Stats & Top Artists recap!"
                textSize = 13f
                setTextColor(theme.mutedTextColor)
            })
        }
        scroll.addView(listCol)
        card.addView(scroll)

        card.addView(TextView(ctx).apply {
            text = "Close"
            textSize = 13.5f
            gravity = Gravity.CENTER
            setTypeface(null, Typeface.BOLD)
            setTextColor(MusicThemeManager.ctaTextColor(theme))
            background = MusicThemeManager.ctaDrawable(theme, 14f, dp)
            setPadding(0, (11 * dp).toInt(), 0, (11 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = (10 * dp).toInt() }
            setOnClickListener {
                MusicHaptics.tick(it)
                dialog.dismiss()
            }
        })
        finalizeAndShow(dialog, card, ctx)
    }

    fun showAnimatedSleepTimerDialog(ctx: Context, onChanged: ((Long) -> Unit)? = null) {
        val theme = MusicThemeManager.current(ctx)
        val dp = ctx.resources.displayMetrics.density
        val (dialog, card) = createStyledDialog(ctx, theme, cancelable = true)

        card.addView(TextView(ctx).apply {
            text = "SLEEP TIMER"
            textSize = 11f
            letterSpacing = 0.08f
            typeface = Typeface.MONOSPACE
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(theme.accentColor)
        })
        card.addView(TextView(ctx).apply {
            text = "Auto-Pause Playback"
            textSize = 17f
            setTypeface(null, Typeface.BOLD)
            setTextColor(theme.primaryTextColor)
            setPadding(0, (2 * dp).toInt(), 0, (12 * dp).toInt())
        })

        var totalTargetMs = MusicPlayerController.sleepTimerRemainingMs().coerceAtLeast(30 * 60_000L)
        val ringView = SleepTimerRingView(ctx).apply {
            accentColor = theme.accentColor
            trackColor = theme.strokeColor
            textColor = theme.primaryTextColor
            mutedColor = theme.mutedTextColor
            layoutParams = LinearLayout.LayoutParams((140 * dp).toInt(), (140 * dp).toInt()).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = (14 * dp).toInt()
            }
        }
        card.addView(ringView)

        val presets = listOf(
            0 to "Off",
            5 to "5m",
            10 to "10m",
            15 to "15m",
            30 to "30m",
            45 to "45m",
            60 to "60m"
        )

        val chipRows = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        fun refreshChips() {
            chipRows.removeAllViews()
            val rem = MusicPlayerController.sleepTimerRemainingMs()
            presets.chunked(4).forEach { chunk ->
                val row = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = (8 * dp).toInt() }
                }
                chunk.forEachIndexed { idx, (mins, label) ->
                    val isOffActive = mins == 0 && rem <= 0L
                    val isPresetNear = mins > 0 && rem in ((mins - 1) * 60_000L + 1L)..(mins * 60_000L + 1000L)
                    val active = isOffActive || isPresetNear
                    row.addView(TextView(ctx).apply {
                        text = label
                        textSize = 12.5f
                        gravity = Gravity.CENTER
                        setTypeface(null, Typeface.BOLD)
                        setTextColor(if (active) MusicThemeManager.ctaTextColor(theme) else theme.primaryTextColor)
                        background = if (active) {
                            MusicThemeManager.ctaDrawable(theme, 14f, dp)
                        } else {
                            MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 14f, dp)
                        }
                        setPadding(0, (10 * dp).toInt(), 0, (10 * dp).toInt())
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                            if (idx < chunk.lastIndex) marginEnd = (6 * dp).toInt()
                        }
                        setOnClickListener {
                            MusicHaptics.confirm(it)
                            MusicPlayerController.setSleepTimer(mins)
                            totalTargetMs = if (mins > 0) mins * 60_000L else 1L
                            ringView.pulseTransition()
                            refreshChips()
                            onChanged?.invoke(MusicPlayerController.sleepTimerRemainingMs())
                        }
                    })
                }
                if (chunk.size < 4) {
                    repeat(4 - chunk.size) {
                        row.addView(View(ctx).apply {
                            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
                        })
                    }
                }
                chipRows.addView(row)
            }
        }
        refreshChips()
        card.addView(chipRows)

        card.addView(TextView(ctx).apply {
            text = "Done"
            textSize = 13.5f
            gravity = Gravity.CENTER
            setTypeface(null, Typeface.BOLD)
            setTextColor(theme.primaryTextColor)
            background = MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 14f, dp)
            setPadding(0, (10 * dp).toInt(), 0, (10 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = (6 * dp).toInt() }
            setOnClickListener {
                MusicHaptics.tick(it)
                dialog.dismiss()
            }
        })

        val handler = Handler(Looper.getMainLooper())
        val ticker = object : Runnable {
            override fun run() {
                if (!dialog.isShowing) return
                val rem = MusicPlayerController.sleepTimerRemainingMs()
                if (rem > totalTargetMs) totalTargetMs = rem
                ringView.updateRemaining(rem, totalTargetMs)
                handler.postDelayed(this, 100L)
            }
        }
        dialog.setOnDismissListener { handler.removeCallbacksAndMessages(null) }
        finalizeAndShow(dialog, card, ctx)
        handler.post(ticker)
    }

    fun showCustomThemeCreatorDialog(ctx: Context, onApply: () -> Unit) {
        val theme = MusicThemeManager.current(ctx)
        val dp = ctx.resources.displayMetrics.density
        val (dialog, card) = createStyledDialog(ctx, theme, cancelable = true)

        card.addView(TextView(ctx).apply {
            text = "CREATE CUSTOM THEME"
            textSize = 11f
            letterSpacing = 0.08f
            typeface = Typeface.MONOSPACE
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(theme.accentColor)
        })
        card.addView(TextView(ctx).apply {
            text = "Design Your Own DotMelo Look"
            textSize = 17f
            setTypeface(null, Typeface.BOLD)
            setTextColor(theme.primaryTextColor)
            setPadding(0, (2 * dp).toInt(), 0, (12 * dp).toInt())
        })

        var chosenLight = theme.isLight
        var chosenBg = theme.bgTopColor
        var chosenAccent = theme.accentColor

        val bgPresets = listOf(
            Triple("OLED Black", Color.parseColor("#000000"), false),
            Triple("Midnight Navy", Color.parseColor("#070B16"), false),
            Triple("Deep Plum", Color.parseColor("#12091C"), false),
            Triple("Forest Dark", Color.parseColor("#06130E"), false),
            Triple("Paper White", Color.parseColor("#F5F5F7"), true),
            Triple("Warm Ivory", Color.parseColor("#FAF6F0"), true),
            Triple("Ice Mist", Color.parseColor("#EFF5FF"), true)
        )
        val accentPresets = listOf(
            "Nothing Red" to Color.parseColor("#D71921"),
            "Emerald" to Color.parseColor("#10B981"),
            "Cobalt" to Color.parseColor("#3B82F6"),
            "Violet" to Color.parseColor("#A855F7"),
            "Amber" to Color.parseColor("#F59E0B"),
            "Cyan" to Color.parseColor("#06B6D4"),
            "Lime" to Color.parseColor("#C8F526"),
            "Rose" to Color.parseColor("#EC4899")
        )

        card.addView(TextView(ctx).apply {
            text = "Background Surface"
            textSize = 12.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(theme.mutedTextColor)
            setPadding(0, 0, 0, (6 * dp).toInt())
        })
        val bgWrap = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        fun renderBgChips() {
            bgWrap.removeAllViews()
            bgPresets.chunked(3).forEach { chunk ->
                val row = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = (6 * dp).toInt() }
                }
                chunk.forEachIndexed { idx, (name, col, isL) ->
                    val sel = chosenBg == col
                    row.addView(TextView(ctx).apply {
                        text = name
                        textSize = 11f
                        gravity = Gravity.CENTER
                        setTypeface(null, Typeface.BOLD)
                        setTextColor(if (isL) Color.BLACK else Color.WHITE)
                        background = MusicThemeManager.pillDrawable(col, if (sel) chosenAccent else theme.strokeColor, 12f, dp)
                        setPadding(0, (9 * dp).toInt(), 0, (9 * dp).toInt())
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                            if (idx < chunk.lastIndex) marginEnd = (6 * dp).toInt()
                        }
                        setOnClickListener {
                            MusicHaptics.tick(it)
                            chosenBg = col
                            chosenLight = isL
                            renderBgChips()
                        }
                    })
                }
                bgWrap.addView(row)
            }
        }
        renderBgChips()
        card.addView(bgWrap)

        card.addView(TextView(ctx).apply {
            text = "Accent Color"
            textSize = 12.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(theme.mutedTextColor)
            setPadding(0, (10 * dp).toInt(), 0, (6 * dp).toInt())
        })
        val accWrap = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        fun renderAccChips() {
            accWrap.removeAllViews()
            accentPresets.chunked(4).forEach { chunk ->
                val row = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = (6 * dp).toInt() }
                }
                chunk.forEachIndexed { idx, (name, col) ->
                    val sel = chosenAccent == col
                    val txtCol = if (ColorUtils.calculateLuminance(col) > 0.5) Color.BLACK else Color.WHITE
                    row.addView(TextView(ctx).apply {
                        text = if (sel) "✓ $name" else name
                        textSize = 10.5f
                        gravity = Gravity.CENTER
                        setTypeface(null, Typeface.BOLD)
                        setTextColor(txtCol)
                        background = MusicThemeManager.pillDrawable(col, if (sel) Color.WHITE else Color.TRANSPARENT, 12f, dp)
                        setPadding(0, (9 * dp).toInt(), 0, (9 * dp).toInt())
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                            if (idx < chunk.lastIndex) marginEnd = (6 * dp).toInt()
                        }
                        setOnClickListener {
                            MusicHaptics.tick(it)
                            chosenAccent = col
                            renderAccChips()
                            renderBgChips()
                        }
                    })
                }
                accWrap.addView(row)
            }
        }
        renderAccChips()
        card.addView(accWrap)

        val btnRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = (10 * dp).toInt() }
        }
        btnRow.addView(TextView(ctx).apply {
            text = "Reset Default"
            textSize = 12.5f
            gravity = Gravity.CENTER
            setTypeface(null, Typeface.BOLD)
            setTextColor(theme.primaryTextColor)
            background = MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 14f, dp)
            setPadding(0, (11 * dp).toInt(), 0, (11 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = (8 * dp).toInt()
            }
            setOnClickListener {
                MusicHaptics.tick(it)
                MusicThemeManager.clearCustomTheme(ctx)
                dialog.dismiss()
                onApply()
            }
        })
        btnRow.addView(TextView(ctx).apply {
            text = "Apply Theme"
            textSize = 12.5f
            gravity = Gravity.CENTER
            setTypeface(null, Typeface.BOLD)
            setTextColor(MusicThemeManager.ctaTextColor(theme))
            background = MusicThemeManager.ctaDrawable(theme, 14f, dp)
            setPadding(0, (11 * dp).toInt(), 0, (11 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener {
                MusicHaptics.confirm(it)
                MusicThemeManager.setCustomTheme(ctx, chosenBg, chosenAccent, chosenLight)
                dialog.dismiss()
                onApply()
            }
        })
        card.addView(btnRow)
        finalizeAndShow(dialog, card, ctx)
    }

    fun showIconGridPickerDialog(
        ctx: Context,
        selectedId: String,
        onSelect: (com.dotmelo.music.theme.LauncherIconManager.AppIconOption) -> Unit
    ) {
        val theme = MusicThemeManager.current(ctx)
        val dp = ctx.resources.displayMetrics.density
        val (dialog, card) = createStyledDialog(ctx, theme, cancelable = true)

        card.addView(TextView(ctx).apply {
            text = "APP ICON"
            textSize = 11f
            letterSpacing = 0.08f
            typeface = Typeface.MONOSPACE
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(theme.accentColor)
        })
        card.addView(TextView(ctx).apply {
            text = "Tap an Icon Style"
            textSize = 17f
            setTypeface(null, Typeface.BOLD)
            setTextColor(theme.primaryTextColor)
            setPadding(0, (2 * dp).toInt(), 0, (14 * dp).toInt())
        })

        val opts = com.dotmelo.music.theme.LauncherIconManager.options
        opts.chunked(3).forEach { chunk ->
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (12 * dp).toInt() }
            }
            chunk.forEachIndexed { idx, opt ->
                val isSel = opt.id == selectedId
                val cell = LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    setPadding((6 * dp).toInt(), (8 * dp).toInt(), (6 * dp).toInt(), (8 * dp).toInt())
                    background = MusicThemeManager.pillDrawable(
                        if (isSel) ColorUtils.setAlphaComponent(theme.accentColor, 38) else theme.elevatedColor,
                        if (isSel) theme.accentColor else theme.strokeColor,
                        20f,
                        dp
                    )
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (idx < chunk.lastIndex) marginEnd = (10 * dp).toInt()
                    }
                    setOnClickListener {
                        MusicHaptics.confirm(it)
                        dialog.dismiss()
                        onSelect(opt)
                    }
                }
                val iconCard = com.google.android.material.card.MaterialCardView(ctx).apply {
                    radius = 16f * dp
                    cardElevation = 0f
                    strokeWidth = (1.5f * dp).toInt().coerceAtLeast(1)
                    strokeColor = if (isSel) theme.accentColor else ColorUtils.setAlphaComponent(opt.ringEnd, 190)
                    setCardBackgroundColor(opt.ringStart)
                    layoutParams = LinearLayout.LayoutParams((58 * dp).toInt(), (58 * dp).toInt())
                }
                val iconStack = android.widget.FrameLayout(ctx).apply {
                    layoutParams = android.widget.FrameLayout.LayoutParams(
                        android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                        android.widget.FrameLayout.LayoutParams.MATCH_PARENT
                    )
                }
                val bgIv = android.widget.ImageView(ctx).apply {
                    setImageResource(opt.bgRes)
                    scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
                    layoutParams = android.widget.FrameLayout.LayoutParams(
                        android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                        android.widget.FrameLayout.LayoutParams.MATCH_PARENT
                    )
                }
                val fgIv = android.widget.ImageView(ctx).apply {
                    setImageResource(opt.fgRes)
                    scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
                    layoutParams = android.widget.FrameLayout.LayoutParams(
                        android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                        android.widget.FrameLayout.LayoutParams.MATCH_PARENT
                    )
                }
                iconStack.addView(bgIv)
                iconStack.addView(fgIv)
                iconCard.addView(iconStack)
                cell.addView(iconCard)
                cell.addView(TextView(ctx).apply {
                    text = opt.name.replace("DotMelo ", "")
                    textSize = 10.5f
                    maxLines = 1
                    gravity = Gravity.CENTER
                    setTypeface(null, if (isSel) Typeface.BOLD else Typeface.NORMAL)
                    setTextColor(if (isSel) theme.accentColor else theme.primaryTextColor)
                    setPadding(0, (5 * dp).toInt(), 0, 0)
                })
                row.addView(cell)
            }
            card.addView(row)
        }

        card.addView(TextView(ctx).apply {
            text = "Close"
            textSize = 13f
            gravity = Gravity.CENTER
            setTypeface(null, Typeface.BOLD)
            setTextColor(theme.mutedTextColor)
            background = MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 14f, dp)
            setPadding(0, (10 * dp).toInt(), 0, (10 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = (4 * dp).toInt() }
            setOnClickListener {
                MusicHaptics.tick(it)
                dialog.dismiss()
            }
        })
        finalizeAndShow(dialog, card, ctx)
    }

    private class SleepTimerRingView(context: Context) : View(context) {
        private val dp = resources.displayMetrics.density
        var accentColor: Int = Color.parseColor("#D71921")
        var trackColor: Int = Color.parseColor("#2B2B33")
        var textColor: Int = Color.WHITE
        var mutedColor: Int = Color.GRAY

        private var remMs: Long = 0L
        private var totalMs: Long = 1L
        private var sweepPhase = 0f

        private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 4f * dp
            strokeCap = Paint.Cap.ROUND
        }
        private val timePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            textSize = 24f * dp
            typeface = Typeface.MONOSPACE
            isFakeBoldText = true
        }
        private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            textSize = 10f * dp
            typeface = Typeface.MONOSPACE
        }
        private val rect = RectF()

        fun updateRemaining(remainingMs: Long, maxMs: Long) {
            remMs = remainingMs.coerceAtLeast(0L)
            totalMs = maxMs.coerceAtLeast(1L)
            sweepPhase = (sweepPhase + 0.14f) % (2f * Math.PI.toFloat())
            invalidate()
        }

        fun pulseTransition() {
            animate().scaleX(1.07f).scaleY(1.07f).setDuration(140L).withEndAction {
                animate().scaleX(1f).scaleY(1f).setDuration(180L).start()
            }.start()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val cx = w / 2f
            val cy = h / 2f
            val radius = minOf(w, h) / 2f - 10f * dp
            rect.set(cx - radius, cy - radius, cx + radius, cy + radius)

            val frac = if (remMs > 0L) (remMs.toFloat() / totalMs.toFloat()).coerceIn(0f, 1f) else 0f
            val dotCount = 32
            val activeDots = (frac * dotCount).toInt()
            for (i in 0 until dotCount) {
                val angle = Math.toRadians(-90.0 + (i * 360.0 / dotCount))
                val dx = cx + (radius * cos(angle)).toFloat()
                val dy = cy + (radius * sin(angle)).toFloat()
                val isHead = remMs > 0L && i == activeDots - 1
                dotPaint.color = when {
                    isHead -> accentColor
                    i < activeDots -> accentColor
                    else -> ColorUtils.setAlphaComponent(trackColor, 175)
                }
                val r = if (isHead) (2.8f + 0.7f * sin(sweepPhase)) * dp else 1.8f * dp
                canvas.drawCircle(dx, dy, r, dotPaint)
            }

            if (remMs > 0L) {
                arcPaint.color = ColorUtils.setAlphaComponent(accentColor, 65)
                canvas.drawArc(rect, -90f, frac * 360f, false, arcPaint)
            }

            timePaint.color = textColor
            val totalSec = (remMs / 1000L).toInt()
            val timeText = if (remMs > 0L) {
                String.format("%02d:%02d", totalSec / 60, totalSec % 60)
            } else {
                "OFF"
            }
            canvas.drawText(timeText, cx, cy + 5f * dp, timePaint)

            labelPaint.color = if (remMs > 0L) accentColor else mutedColor
            canvas.drawText(if (remMs > 0L) "COUNTING" else "INACTIVE", cx, cy + 23f * dp, labelPaint)
        }
    }

    fun showPlatformShareDialog(ctx: Context) {
        val theme = MusicThemeManager.current(ctx)
        val dp = ctx.resources.displayMetrics.density
        val (dialog, card) = createStyledDialog(ctx, theme, cancelable = true)

        card.addView(TextView(ctx).apply {
            text = "✦ SHARE DOTMELO ANDROID"
            textSize = 11f
            letterSpacing = 0.08f
            typeface = Typeface.MONOSPACE
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(theme.accentColor)
        })
        card.addView(TextView(ctx).apply {
            text = "Download, Updates & Source"
            textSize = 18.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(theme.primaryTextColor)
            setPadding(0, (3 * dp).toInt(), 0, (4 * dp).toInt())
        })
        card.addView(TextView(ctx).apply {
            text = "Share official DotMelo Android APK downloads, screenshots portal, or auto-updates via Obtainium."
            textSize = 12f
            setTextColor(theme.mutedTextColor)
            setPadding(0, 0, 0, (14 * dp).toInt())
        })

        data class PlatformItem(val badge: String, val title: String, val sub: String, val url: String, val shareMsg: String)
        val platforms = listOf(
            PlatformItem(
                "APK",
                "Direct Android APK (v${com.dotmelo.music.BuildConfig.VERSION_NAME})",
                "R8 Multi-ABI signed packages • Android 6.0 – 16+",
                "https://github.com/adityasaini404/DotMelo/releases/latest",
                "Download DotMelo v${com.dotmelo.music.BuildConfig.VERSION_NAME} for Android (320kbps + 1080p Reels + Material 3):\nhttps://github.com/adityasaini404/DotMelo/releases/latest"
            ),
            PlatformItem(
                "SITE",
                "Official Download & Showcase Portal",
                "Screenshots, Multi-ABI APKs, Checksums & FAQ",
                "https://adityasaini404.github.io/DotMelo/#download",
                "Get DotMelo for Android from the official download page:\nhttps://adityasaini404.github.io/DotMelo/#download"
            ),
            PlatformItem(
                "UPD",
                "Obtainium One-Tap Auto-Updates",
                "Track & install new GitHub Releases automatically",
                "https://apps.obtainium.imranr.dev/redirect?r=obtainium://app/%7B%22id%22%3A%22com.dotmelo.music%22%2C%22url%22%3A%22https%3A%2F%2Fgithub.com%2Fadityasaini404%2FDotMelo%22%2C%22author%22%3A%22adityasaini404%22%2C%22name%22%3A%22DotMelo%22%7D",
                "Add DotMelo to Obtainium for auto-updates:\nhttps://apps.obtainium.imranr.dev/redirect?r=obtainium://app/%7B%22id%22%3A%22com.dotmelo.music%22%2C%22url%22%3A%22https%3A%2F%2Fgithub.com%2Fadityasaini404%2FDotMelo%22%2C%22author%22%3A%22adityasaini404%22%2C%22name%22%3A%22DotMelo%22%7D"
            ),
            PlatformItem(
                "GIT",
                "GitHub Open-Source Repository",
                "Inspect source code, GPL-3.0 license & report issues",
                "https://github.com/adityasaini404/DotMelo",
                "Check out DotMelo — Open-Source Music & HD Video Player for Android:\nhttps://github.com/adityasaini404/DotMelo"
            )
        )

        platforms.forEach { p ->
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding((12 * dp).toInt(), (11 * dp).toInt(), (12 * dp).toInt(), (11 * dp).toInt())
                background = MusicThemeManager.cardDrawable(theme, 16f, dp)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (8 * dp).toInt() }
            }
            val tag = TextView(ctx).apply {
                text = p.badge
                textSize = 10f
                typeface = Typeface.MONOSPACE
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(MusicThemeManager.ctaTextColor(theme))
                gravity = Gravity.CENTER
                background = MusicThemeManager.ctaDrawable(theme, 10f, dp)
                layoutParams = LinearLayout.LayoutParams((42 * dp).toInt(), (32 * dp).toInt()).apply {
                    marginEnd = (11 * dp).toInt()
                }
            }
            val col = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            col.addView(TextView(ctx).apply {
                text = p.title
                textSize = 13.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(theme.primaryTextColor)
            })
            col.addView(TextView(ctx).apply {
                text = p.sub
                textSize = 11f
                setTextColor(theme.mutedTextColor)
            })
            val shareAction = TextView(ctx).apply {
                text = "↗ Share"
                textSize = 11.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(theme.accentColor)
                background = MusicThemeManager.pillDrawable(
                    ColorUtils.setAlphaComponent(theme.accentColor, 26),
                    ColorUtils.setAlphaComponent(theme.accentColor, 140),
                    12f,
                    dp
                )
                setPadding((10 * dp).toInt(), (6 * dp).toInt(), (10 * dp).toInt(), (6 * dp).toInt())
                setOnClickListener {
                    MusicHaptics.confirm(it)
                    val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(android.content.Intent.EXTRA_TEXT, p.shareMsg)
                    }
                    ctx.startActivity(android.content.Intent.createChooser(send, "Share ${p.title}"))
                }
            }
            row.setOnClickListener {
                MusicHaptics.tick(it)
                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText(p.title, p.url))
                android.widget.Toast.makeText(ctx, "Copied link: ${p.url}", android.widget.Toast.LENGTH_SHORT).show()
            }
            row.addView(tag)
            row.addView(col)
            row.addView(shareAction)
            card.addView(row)
        }

        val closeBtn = TextView(ctx).apply {
            text = "Done"
            gravity = Gravity.CENTER
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setTextColor(theme.primaryTextColor)
            background = MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 14f, dp)
            setPadding(0, (11 * dp).toInt(), 0, (11 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = (4 * dp).toInt() }
            setOnClickListener { MusicHaptics.tick(it); dialog.dismiss() }
        }
        card.addView(closeBtn)
        finalizeAndShow(dialog, card, ctx)
    }

    @Suppress("UNUSED_PARAMETER")
    fun showUserAccountDialog(
        ctx: Context,
        scope: kotlinx.coroutines.CoroutineScope,
        onProfileChanged: () -> Unit
    ) {
        showGuestDisplayNameDialog(ctx, onProfileChanged = { _ -> onProfileChanged() })
    }

    /**
     * Minimal, frictionless Guest Display Name editor (no account/password required).
     */
    fun showGuestDisplayNameDialog(
        ctx: Context,
        titleText: String = "Your Display Name",
        subtitleText: String = "Shown in Listening Party chat & participant list.",
        onProfileChanged: (String) -> Unit
    ) {
        val theme = MusicThemeManager.current(ctx)
        val dp = ctx.resources.displayMetrics.density
        val (dialog, card) = createStyledDialog(ctx, theme, cancelable = true)
        val profile = UserVaultManager.ensureInitialized(ctx)
        var chosenColor = profile.avatarColorHex

        card.addView(TextView(ctx).apply {
            text = titleText
            textSize = 18.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(theme.primaryTextColor)
        })
        card.addView(TextView(ctx).apply {
            text = subtitleText
            textSize = 12f
            setTextColor(theme.mutedTextColor)
            setPadding(0, (3 * dp).toInt(), 0, (12 * dp).toInt())
        })

        val swRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (12 * dp).toInt() }
        }
        fun renderSwatches() {
            swRow.removeAllViews()
            UserVaultManager.avatarColors.forEach { (hex, _) ->
                val sel = chosenColor.equals(hex, true)
                swRow.addView(TextView(ctx).apply {
                    text = if (sel) "✓" else ""
                    gravity = Gravity.CENTER
                    textSize = 13f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(Color.WHITE)
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(Color.parseColor(hex))
                        setStroke((if (sel) 2.5f else 1f).times(dp).toInt().coerceAtLeast(1), if (sel) Color.WHITE else theme.strokeColor)
                    }
                    layoutParams = LinearLayout.LayoutParams((34 * dp).toInt(), (34 * dp).toInt()).apply {
                        marginEnd = (8 * dp).toInt()
                    }
                    setOnClickListener {
                        MusicHaptics.tick(it)
                        chosenColor = hex
                        renderSwatches()
                    }
                })
            }
        }
        renderSwatches()
        card.addView(swRow)

        val nameEt = EditText(ctx).apply {
            setText(profile.displayName)
            hint = "Enter display name"
            maxLines = 1
            textSize = 15f
            setTextColor(theme.primaryTextColor)
            setHintTextColor(theme.mutedTextColor)
            setPadding((14 * dp).toInt(), (12 * dp).toInt(), (14 * dp).toInt(), (12 * dp).toInt())
            background = MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 16f, dp)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (6 * dp).toInt() }
        }
        card.addView(nameEt)

        val errTv = TextView(ctx).apply {
            textSize = 11.5f
            setTextColor(Color.parseColor("#EF4444"))
            visibility = View.GONE
            setPadding((4 * dp).toInt(), 0, 0, (8 * dp).toInt())
        }
        card.addView(errTv)

        val btnRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = (8 * dp).toInt() }
        }
        btnRow.addView(TextView(ctx).apply {
            text = "Cancel"
            gravity = Gravity.CENTER
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setTextColor(theme.mutedTextColor)
            background = MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 14f, dp)
            setPadding(0, (12 * dp).toInt(), 0, (12 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = (8 * dp).toInt()
            }
            setOnClickListener { MusicHaptics.tick(it); dialog.dismiss() }
        })
        btnRow.addView(TextView(ctx).apply {
            text = "Save Name"
            gravity = Gravity.CENTER
            textSize = 13.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(MusicThemeManager.ctaTextColor(theme))
            background = MusicThemeManager.ctaDrawable(theme, 14f, dp)
            setPadding(0, (12 * dp).toInt(), 0, (12 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.3f)
            setOnClickListener {
                MusicHaptics.confirm(it)
                val v = UserVaultManager.validateGuestName(nameEt.text?.toString().orEmpty())
                if (v.isFailure) {
                    errTv.text = v.exceptionOrNull()?.message ?: "Invalid name"
                    errTv.visibility = View.VISIBLE
                    return@setOnClickListener
                }
                val clean = v.getOrThrow()
                UserVaultManager.setGuestProfile(ctx, clean, chosenColor)
                dialog.dismiss()
                onProfileChanged(clean)
            }
        })
        card.addView(btnRow)
        finalizeAndShow(dialog, card, ctx)
    }

    /**
     * Minimal Guest Party Joining Dialog triggered when joining via invite link / quick code:
     * Zero login or password — asks only for display name + confirms 4-digit room code.
     */
    fun showGuestJoinPartyDialog(
        ctx: Context,
        initialRoomCode: String = "",
        lockRoomCode: Boolean = false,
        onConfirmJoin: (displayName: String, roomCode: String) -> Unit
    ) {
        val theme = MusicThemeManager.current(ctx)
        val dp = ctx.resources.displayMetrics.density
        val (dialog, card) = createStyledDialog(ctx, theme, cancelable = true)
        val profile = UserVaultManager.ensureInitialized(ctx)

        card.addView(TextView(ctx).apply {
            text = if (initialRoomCode.length == 4) "JOIN PARTY #$initialRoomCode" else "JOIN LISTENING PARTY"
            textSize = 11f
            letterSpacing = 0.08f
            typeface = Typeface.MONOSPACE
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(theme.accentColor)
        })
        card.addView(TextView(ctx).apply {
            text = "What should friends call you?"
            textSize = 19f
            setTypeface(null, Typeface.BOLD)
            setTextColor(theme.primaryTextColor)
            setPadding(0, (4 * dp).toInt(), 0, (4 * dp).toInt())
        })
        card.addView(TextView(ctx).apply {
            text = "No sign-up needed. Guest session #${profile.guestSessionId.take(6)} is ready."
            textSize = 12f
            setTextColor(theme.mutedTextColor)
            setPadding(0, 0, 0, (14 * dp).toInt())
        })

        val nameEt = EditText(ctx).apply {
            setText(profile.displayName)
            hint = "Your Display Name"
            maxLines = 1
            textSize = 15f
            setTextColor(theme.primaryTextColor)
            setHintTextColor(theme.mutedTextColor)
            setPadding((14 * dp).toInt(), (12 * dp).toInt(), (14 * dp).toInt(), (12 * dp).toInt())
            background = MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 16f, dp)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (10 * dp).toInt() }
        }
        card.addView(nameEt)

        val codeEt = EditText(ctx).apply {
            setText(initialRoomCode)
            hint = "4-digit Party code"
            inputType = InputType.TYPE_CLASS_NUMBER
            isEnabled = !lockRoomCode
            maxLines = 1
            textSize = 15f
            typeface = Typeface.MONOSPACE
            setTextColor(theme.primaryTextColor)
            setHintTextColor(theme.mutedTextColor)
            setPadding((14 * dp).toInt(), (12 * dp).toInt(), (14 * dp).toInt(), (12 * dp).toInt())
            background = MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 16f, dp)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = (8 * dp).toInt()
                if (lockRoomCode && initialRoomCode.length == 4) visibility = View.GONE
            }
        }
        card.addView(codeEt)

        val errTv = TextView(ctx).apply {
            textSize = 11.5f
            setTextColor(Color.parseColor("#EF4444"))
            visibility = View.GONE
            setPadding((4 * dp).toInt(), 0, 0, (6 * dp).toInt())
        }
        card.addView(errTv)

        val actions = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = (6 * dp).toInt() }
        }
        actions.addView(TextView(ctx).apply {
            text = "Cancel"
            gravity = Gravity.CENTER
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setTextColor(theme.mutedTextColor)
            background = MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 14f, dp)
            setPadding(0, (12 * dp).toInt(), 0, (12 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = (8 * dp).toInt()
            }
            setOnClickListener { MusicHaptics.tick(it); dialog.dismiss() }
        })
        actions.addView(TextView(ctx).apply {
            text = "Join Party →"
            gravity = Gravity.CENTER
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            setTextColor(MusicThemeManager.ctaTextColor(theme))
            background = MusicThemeManager.ctaDrawable(theme, 14f, dp)
            setPadding(0, (12 * dp).toInt(), 0, (12 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.4f)
            setOnClickListener {
                MusicHaptics.confirm(it)
                val vName = UserVaultManager.validateGuestName(nameEt.text?.toString().orEmpty())
                if (vName.isFailure) {
                    errTv.text = vName.exceptionOrNull()?.message ?: "Enter display name"
                    errTv.visibility = View.VISIBLE
                    return@setOnClickListener
                }
                val cleanCode = (if (lockRoomCode) initialRoomCode else codeEt.text?.toString().orEmpty()).filter { it.isDigit() }
                if (cleanCode.length != 4) {
                    errTv.text = "Enter a valid 4-digit room code"
                    errTv.visibility = View.VISIBLE
                    return@setOnClickListener
                }
                val safeName = vName.getOrThrow()
                UserVaultManager.setGuestProfile(ctx, safeName)
                dialog.dismiss()
                onConfirmJoin(safeName, cleanCode)
            }
        })
        card.addView(actions)
        finalizeAndShow(dialog, card, ctx)
    }

    /**
     * Instagram-style functional Bottom Sheet for sharing tracks, reels & party links:
     * Native Share Sheet, Copy Link, WhatsApp, Telegram, and Direct Send to Active Party.
     */
    fun showInstagramShareSheet(
        ctx: Context,
        title: String,
        subtitle: String,
        shareUrl: String,
        track: MusicTrack? = null
    ) {
        val theme = MusicThemeManager.current(ctx)
        val dp = ctx.resources.displayMetrics.density
        val dialog = com.google.android.material.bottomsheet.BottomSheetDialog(ctx)
        val shareText = "$title — $subtitle\nListen on DotMelo:\n$shareUrl"

        val redTrans = MusicThemeManager.isReducedTransparency(ctx)
        val sheet = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            val r = 24f * dp
            background = if (theme.isGlass) {
                LiquidGlassDrawable(theme, 26f, dp, highlighted = false, variant = GlassVariant.SHEET, reducedTransparency = redTrans)
            } else {
                GradientDrawable().apply {
                    setColor(MusicThemeManager.modalColor(theme))
                    cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
                    setStroke((1f * dp).toInt().coerceAtLeast(1), theme.strokeColor)
                }
            }
            setPadding((20 * dp).toInt(), (16 * dp).toInt(), (20 * dp).toInt(), (26 * dp).toInt())
        }

        sheet.addView(View(ctx).apply {
            background = MusicThemeManager.pillDrawable(ColorUtils.setAlphaComponent(theme.mutedTextColor, 110), Color.TRANSPARENT, 3f, dp)
            layoutParams = LinearLayout.LayoutParams((42 * dp).toInt(), (4 * dp).toInt()).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = (14 * dp).toInt()
            }
        })

        sheet.addView(TextView(ctx).apply {
            text = "Share"
            textSize = 18.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(theme.primaryTextColor)
        })
        sheet.addView(TextView(ctx).apply {
            text = "$title • $subtitle"
            textSize = 12f
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setTextColor(theme.mutedTextColor)
            setPadding(0, (3 * dp).toInt(), 0, (16 * dp).toInt())
        })

        fun addShareAction(iconRes: Int, label: String, badge: String, highlight: Boolean = false, onClick: () -> Unit) {
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = if (theme.isGlass) {
                    LiquidGlassDrawable(theme, 16f, dp, highlighted = highlight, variant = GlassVariant.PILL, reducedTransparency = redTrans)
                } else {
                    MusicThemeManager.pillDrawable(
                        if (highlight) ColorUtils.blendARGB(theme.elevatedColor, theme.accentColor, 0.2f) else theme.elevatedColor,
                        if (highlight) theme.accentColor else theme.strokeColor,
                        16f,
                        dp
                    )
                }
                setPadding((14 * dp).toInt(), (12 * dp).toInt(), (14 * dp).toInt(), (12 * dp).toInt())
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (9 * dp).toInt() }
                LiquidSpring.attachGlassTouchPhysics(this, pressScale = 0.975f)
                setOnClickListener {
                    MusicHaptics.confirm(it)
                    dialog.dismiss()
                    onClick()
                }
            }
            val iv = android.widget.ImageView(ctx).apply {
                setImageResource(iconRes)
                imageTintList = ColorStateList.valueOf(if (highlight) theme.accentColor else theme.primaryTextColor)
                layoutParams = LinearLayout.LayoutParams((22 * dp).toInt(), (22 * dp).toInt()).apply {
                    marginEnd = (12 * dp).toInt()
                }
            }
            row.addView(iv)
            row.addView(TextView(ctx).apply {
                text = label
                textSize = 14f
                setTypeface(null, Typeface.BOLD)
                setTextColor(theme.primaryTextColor)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            row.addView(TextView(ctx).apply {
                text = badge
                textSize = 11f
                setTypeface(null, Typeface.BOLD)
                setTextColor(if (highlight) theme.accentColor else theme.mutedTextColor)
            })
            sheet.addView(row)
        }

        val partySt = PartyRoomManager.roomState.value
        if (partySt.active && track != null) {
            addShareAction(R.drawable.ic_party, "Send to Party #${partySt.roomCode}", if (partySt.isHost) "Queue" else "Suggest", highlight = true) {
                PartyRoomManager.suggestOrPlayTrack(track, addToQueueOnly = false)
                android.widget.Toast.makeText(ctx, "Shared to Party #${partySt.roomCode}!", android.widget.Toast.LENGTH_SHORT).show()
            }
        }

        addShareAction(R.drawable.ic_link, "Copy Link", "Clipboard") {
            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            cm.setPrimaryClip(android.content.ClipData.newPlainText("DotMelo Link", shareUrl))
            android.widget.Toast.makeText(ctx, "Link copied!", android.widget.Toast.LENGTH_SHORT).show()
        }

        addShareAction(R.drawable.ic_share, "Share via WhatsApp", "WhatsApp") {
            val waUri = android.net.Uri.parse("https://wa.me/?text=${android.net.Uri.encode(shareText)}")
            val i = android.content.Intent(android.content.Intent.ACTION_VIEW, waUri)
            runCatching { ctx.startActivity(i) }.onFailure {
                android.widget.Toast.makeText(ctx, "Could not open WhatsApp", android.widget.Toast.LENGTH_SHORT).show()
            }
        }

        addShareAction(R.drawable.ic_comment, "Share via Telegram", "Telegram") {
            val tgUri = android.net.Uri.parse(
                "https://t.me/share/url?url=${android.net.Uri.encode(shareUrl)}&text=${android.net.Uri.encode("$title — $subtitle")}"
            )
            val i = android.content.Intent(android.content.Intent.ACTION_VIEW, tgUri)
            runCatching { ctx.startActivity(i) }.onFailure {
                android.widget.Toast.makeText(ctx, "Could not open Telegram", android.widget.Toast.LENGTH_SHORT).show()
            }
        }

        addShareAction(R.drawable.ic_share, "More Apps (Native Share)", "System") {
            runCatching {
                ctx.startActivity(
                    android.content.Intent.createChooser(
                        android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(android.content.Intent.EXTRA_SUBJECT, title)
                            putExtra(android.content.Intent.EXTRA_TEXT, shareText)
                        },
                        "Share via"
                    )
                )
            }
        }

        dialog.setContentView(sheet)
        attachGlassSheetPhysics(dialog, sheet, ctx)
        dialog.show()
    }

    /**
     * Quick Theme & Player Style Studio triggered from the pinned top-header Theme pill.
     */
    fun showThemeQuickStudioDialog(
        ctx: Context,
        onThemeChanged: () -> Unit,
        onOpenPlayerPreview: (() -> Unit)? = null
    ) {
        val activeTheme = MusicThemeManager.current(ctx)
        val dp = ctx.resources.displayMetrics.density
        val (dialog, card) = createStyledDialog(ctx, activeTheme, cancelable = true)

        card.addView(TextView(ctx).apply {
            text = "THEME & PLAYER STUDIO"
            textSize = 10.5f
            letterSpacing = 0.08f
            typeface = Typeface.MONOSPACE
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(activeTheme.accentColor)
        })
        card.addView(TextView(ctx).apply {
            text = "Customize Look, Mode & Player UI"
            textSize = 17f
            setTypeface(null, Typeface.BOLD)
            setTextColor(activeTheme.primaryTextColor)
            setPadding(0, (2 * dp).toInt(), 0, (12 * dp).toInt())
        })

        // Dark / Light instant switcher
        val modeRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (12 * dp).toInt() }
        }
        listOf(false to "☾ Dark Mode", true to "☀ Light Mode").forEachIndexed { idx, (wantLight, lbl) ->
            val isOn = activeTheme.isLight == wantLight
            modeRow.addView(TextView(ctx).apply {
                text = lbl
                textSize = 12.5f
                gravity = Gravity.CENTER
                setTypeface(null, Typeface.BOLD)
                setTextColor(if (isOn) MusicThemeManager.ctaTextColor(activeTheme) else activeTheme.primaryTextColor)
                setPadding(0, (10 * dp).toInt(), 0, (10 * dp).toInt())
                background = if (isOn) MusicThemeManager.ctaDrawable(activeTheme, 14f, dp)
                else MusicThemeManager.pillDrawable(activeTheme.elevatedColor, activeTheme.strokeColor, 14f, dp)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx == 0) marginEnd = (8 * dp).toInt()
                }
                setOnClickListener {
                    MusicHaptics.confirm(it)
                    if (activeTheme.isLight != wantLight) {
                        MusicThemeManager.toggleNothingDarkLight(ctx)
                        onThemeChanged()
                    }
                    dialog.dismiss()
                    showThemeQuickStudioDialog(ctx, onThemeChanged, onOpenPlayerPreview)
                }
            })
        }
        card.addView(modeRow)

        val scrollBody = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }

        scrollBody.addView(TextView(ctx).apply {
            text = "App Theme"
            textSize = 12.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(activeTheme.mutedTextColor)
            setPadding(0, 0, 0, (8 * dp).toInt())
        })
        val themePairs = MusicThemeManager.themes.chunked(2)
        themePairs.forEach { pair ->
            val r = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (7 * dp).toInt() }
            }
            pair.forEachIndexed { cIdx, t ->
                val isSel = t.id == activeTheme.id
                val item = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding((10 * dp).toInt(), (9 * dp).toInt(), (10 * dp).toInt(), (9 * dp).toInt())
                    background = GradientDrawable().apply {
                        setColor(t.surfaceColor)
                        cornerRadius = 14f * dp
                        setStroke(
                            ((if (isSel) 2f else 1f) * dp).toInt().coerceAtLeast(1),
                            if (isSel) t.accentColor else t.strokeColor
                        )
                    }
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (cIdx == 0 && pair.size > 1) marginEnd = (7 * dp).toInt()
                    }
                    setOnClickListener {
                        MusicHaptics.confirm(it)
                        MusicThemeManager.setTheme(ctx, t.id)
                        onThemeChanged()
                        dialog.dismiss()
                    }
                }
                item.addView(View(ctx).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(t.accentColor)
                    }
                    layoutParams = LinearLayout.LayoutParams((12 * dp).toInt(), (12 * dp).toInt()).apply {
                        marginEnd = (8 * dp).toInt()
                    }
                })
                item.addView(TextView(ctx).apply {
                    text = if (isSel) "${t.name} ✓" else t.name
                    textSize = 11.5f
                    maxLines = 1
                    setTypeface(null, if (isSel) Typeface.BOLD else Typeface.NORMAL)
                    setTextColor(t.primaryTextColor)
                })
                r.addView(item)
            }
            if (pair.size == 1) {
                r.addView(View(ctx).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) })
            }
            scrollBody.addView(r)
        }

        scrollBody.addView(TextView(ctx).apply {
            text = "Now Playing Screen UI"
            textSize = 12.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(activeTheme.mutedTextColor)
            setPadding(0, (8 * dp).toInt(), 0, (8 * dp).toInt())
        })
        val curStyle = MusicThemeManager.getPlayerStyle(ctx)
        val stylePairs = MusicThemeManager.nowPlayingStyles.chunked(2)
        stylePairs.forEach { pair ->
            val r = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (7 * dp).toInt() }
            }
            pair.forEachIndexed { cIdx, (sId, sLabel) ->
                val isSel = sId == curStyle
                r.addView(TextView(ctx).apply {
                    text = if (isSel) "✓ $sLabel" else sLabel
                    textSize = 11.5f
                    maxLines = 1
                    gravity = Gravity.CENTER
                    setTypeface(null, if (isSel) Typeface.BOLD else Typeface.NORMAL)
                    setTextColor(if (isSel) MusicThemeManager.ctaTextColor(activeTheme) else activeTheme.primaryTextColor)
                    setPadding((8 * dp).toInt(), (9 * dp).toInt(), (8 * dp).toInt(), (9 * dp).toInt())
                    background = if (isSel) MusicThemeManager.ctaDrawable(activeTheme, 13f, dp)
                    else MusicThemeManager.pillDrawable(activeTheme.elevatedColor, activeTheme.strokeColor, 13f, dp)
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (cIdx == 0 && pair.size > 1) marginEnd = (7 * dp).toInt()
                    }
                    setOnClickListener {
                        MusicHaptics.confirm(it)
                        MusicThemeManager.setPlayerStyle(ctx, sId)
                        onThemeChanged()
                        dialog.dismiss()
                        onOpenPlayerPreview?.invoke() ?: showThemeQuickStudioDialog(ctx, onThemeChanged, null)
                    }
                })
            }
            if (pair.size == 1) {
                r.addView(View(ctx).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) })
            }
            scrollBody.addView(r)
        }

        val scroll = NestedScrollView(ctx).apply {
            isNestedScrollingEnabled = true
            isVerticalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (310 * dp).toInt()
            )
            addView(scrollBody)
        }
        card.addView(scroll)

        val btnRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = (12 * dp).toInt() }
        }
        btnRow.addView(TextView(ctx).apply {
            text = "Custom Theme ✦"
            textSize = 12.5f
            gravity = Gravity.CENTER
            setTypeface(null, Typeface.BOLD)
            setTextColor(MusicThemeManager.ctaTextColor(activeTheme))
            background = MusicThemeManager.ctaDrawable(activeTheme, 14f, dp)
            setPadding(0, (11 * dp).toInt(), 0, (11 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = (8 * dp).toInt()
            }
            setOnClickListener {
                MusicHaptics.confirm(it)
                dialog.dismiss()
                showCustomThemeCreatorDialog(ctx, onThemeChanged)
            }
        })
        if (onOpenPlayerPreview != null) {
            btnRow.addView(TextView(ctx).apply {
                text = "Open Player ▶"
                textSize = 12.5f
                gravity = Gravity.CENTER
                setTypeface(null, Typeface.BOLD)
                setTextColor(activeTheme.primaryTextColor)
                background = MusicThemeManager.pillDrawable(activeTheme.elevatedColor, activeTheme.strokeColor, 14f, dp)
                setPadding(0, (11 * dp).toInt(), 0, (11 * dp).toInt())
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = (8 * dp).toInt()
                }
                setOnClickListener {
                    MusicHaptics.tick(it)
                    dialog.dismiss()
                    onOpenPlayerPreview()
                }
            })
        }
        btnRow.addView(TextView(ctx).apply {
            text = "Done"
            textSize = 12.5f
            gravity = Gravity.CENTER
            setTypeface(null, Typeface.BOLD)
            setTextColor(activeTheme.mutedTextColor)
            background = MusicThemeManager.pillDrawable(activeTheme.elevatedColor, activeTheme.strokeColor, 14f, dp)
            setPadding((14 * dp).toInt(), (11 * dp).toInt(), (14 * dp).toInt(), (11 * dp).toInt())
            setOnClickListener {
                MusicHaptics.tick(it)
                dialog.dismiss()
            }
        })
        card.addView(btnRow)
        finalizeAndShow(dialog, card, ctx)
    }

    /**
     * Live miniature wireframe preview rendered directly in the active Dark/Light & accent theme
     * for each of the 5 flagship Player UI stages.
     */
    private class StageMiniPreviewView(
        ctx: Context,
        private val stageId: String,
        private var theme: MusicTheme,
        private var selected: Boolean
    ) : View(ctx) {
        private val dp = resources.displayMetrics.density
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val path = android.graphics.Path()
        private val rect = RectF()

        fun bind(nextTheme: MusicTheme, isSel: Boolean) {
            theme = nextTheme
            selected = isSel
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 4f || h <= 4f) return

            val r = 10f * dp
            paint.style = Paint.Style.FILL
            paint.color = if (theme.isLight) ColorUtils.blendARGB(theme.bgTopColor, theme.accentColor, 0.08f)
            else ColorUtils.blendARGB(theme.bgTopColor, theme.accentColor, 0.14f)
            rect.set(0f, 0f, w, h)
            canvas.drawRoundRect(rect, r, r, paint)

            val ink = theme.primaryTextColor
            val muted = ColorUtils.setAlphaComponent(ink, 90)
            val acc = theme.accentColor

            when (stageId) {
                "vinyl_turntable" -> {
                    // Spinning dark vinyl platter + chrome tonearm
                    val cx = w * 0.42f
                    val cy = h * 0.40f
                    val outerR = minOf(w, h) * 0.31f
                    paint.color = Color.parseColor("#1D2028")
                    canvas.drawCircle(cx, cy, outerR, paint)
                    paint.color = acc
                    canvas.drawCircle(cx, cy, outerR * 0.42f, paint)
                    strokePaint.color = ColorUtils.setAlphaComponent(ink, 175)
                    strokePaint.strokeWidth = 1.8f * dp
                    canvas.drawLine(w * 0.80f, h * 0.16f, cx + outerR * 0.48f, cy + outerR * 0.35f, strokePaint)
                    paint.color = ink
                    canvas.drawCircle(w * 0.80f, h * 0.16f, 2.4f * dp, paint)
                    paint.color = acc
                    canvas.drawCircle(w * 0.80f, h * 0.68f, 3.2f * dp, paint)
                }
                "arc_dial" -> {
                    // Upper bleed + curved arc scrubber + lyric lines
                    paint.color = ColorUtils.setAlphaComponent(acc, if (theme.isLight) 42 else 68)
                    rect.set(0f, 0f, w, h * 0.45f)
                    canvas.drawRoundRect(rect, r, r, paint)
                    path.reset()
                    path.moveTo(4f * dp, h * 0.60f)
                    path.quadTo(w * 0.52f, h * 0.46f, w - 4f * dp, h * 0.28f)
                    strokePaint.color = muted
                    strokePaint.strokeWidth = 1.8f * dp
                    canvas.drawPath(path, strokePaint)
                    paint.color = acc
                    canvas.drawCircle(w * 0.54f, h * 0.46f, 3.2f * dp, paint)
                    paint.color = ink
                    canvas.drawRoundRect(RectF(6f * dp, h * 0.68f, w * 0.68f, h * 0.75f), 2f * dp, 2f * dp, paint)
                    paint.color = muted
                    canvas.drawRoundRect(RectF(6f * dp, h * 0.80f, w * 0.50f, h * 0.86f), 2f * dp, 2f * dp, paint)
                }
                "material_you" -> {
                    // Upper bleed art + wavy bar + 3-pill transport deck
                    paint.color = ColorUtils.setAlphaComponent(acc, if (theme.isLight) 48 else 85)
                    rect.set(0f, 0f, w, h * 0.48f)
                    canvas.drawRoundRect(rect, r, r, paint)
                    paint.color = ink
                    canvas.drawRoundRect(RectF(6f * dp, h * 0.54f, w * 0.56f, h * 0.60f), 2f * dp, 2f * dp, paint)
                    paint.color = acc
                    canvas.drawRoundRect(RectF(6f * dp, h * 0.65f, w - 6f * dp, h * 0.69f), 2f * dp, 2f * dp, paint)
                    val pTop = h * 0.74f
                    val pBot = h * 0.90f
                    paint.color = muted
                    canvas.drawRoundRect(RectF(5f * dp, pTop, w * 0.30f, pBot), 4f * dp, 4f * dp, paint)
                    canvas.drawRoundRect(RectF(w * 0.70f, pTop, w - 5f * dp, pBot), 4f * dp, 4f * dp, paint)
                    paint.color = acc
                    canvas.drawRoundRect(RectF(w * 0.34f, pTop, w * 0.66f, pBot), 4f * dp, 4f * dp, paint)
                }
                "liquid_glass" -> {
                    // Translucent floating glass artwork + frosted glass pill deck
                    paint.color = ColorUtils.setAlphaComponent(acc, 54)
                    canvas.drawRoundRect(RectF(w * 0.18f, h * 0.12f, w * 0.82f, h * 0.56f), 7f * dp, 7f * dp, paint)
                    strokePaint.color = if (theme.isLight) Color.WHITE else Color.parseColor("#88FFFFFF")
                    strokePaint.strokeWidth = 1.2f * dp
                    canvas.drawRoundRect(RectF(w * 0.18f, h * 0.12f, w * 0.82f, h * 0.56f), 7f * dp, 7f * dp, strokePaint)
                    paint.color = ColorUtils.setAlphaComponent(if (theme.isLight) Color.WHITE else Color.BLACK, 130)
                    canvas.drawRoundRect(RectF(5f * dp, h * 0.64f, w - 5f * dp, h * 0.90f), 6f * dp, 6f * dp, paint)
                    paint.color = acc
                    canvas.drawCircle(w * 0.5f, h * 0.77f, 4.5f * dp, paint)
                }
                else -> { // "nothing_dots" Dot Console
                    paint.color = muted
                    canvas.drawRoundRect(RectF(w * 0.22f, h * 0.12f, w * 0.78f, h * 0.50f), 4f * dp, 4f * dp, paint)
                    // 4x2 dot matrix LED dots
                    for (c in 0..5) {
                        val dx = w * 0.18f + c * (w * 0.125f)
                        paint.color = if (c == 4) acc else ink
                        canvas.drawCircle(dx, h * 0.62f, 1.4f * dp, paint)
                    }
                    // Dotted seek + circle dot button
                    for (c in 0..6) {
                        val dx = w * 0.15f + c * (w * 0.115f)
                        paint.color = if (c <= 3) ink else muted
                        canvas.drawCircle(dx, h * 0.74f, 1.1f * dp, paint)
                    }
                    paint.color = acc
                    canvas.drawCircle(w * 0.5f, h * 0.86f, 4.2f * dp, paint)
                }
            }

            if (selected) {
                strokePaint.color = acc
                strokePaint.strokeWidth = 1.6f * dp
                rect.set(0.8f * dp, 0.8f * dp, w - 0.8f * dp, h - 0.8f * dp)
                canvas.drawRoundRect(rect, r, r, strokePaint)
            }
        }
    }

    /**
     * Ultra-Level Interactive Player UI & Theme Studio Switcher opened from Player or Settings.
     * Displays the 5 cohesive player switchers bound cleanly to Dark/Light and Theme Families.
     */
    fun showPlayerStyleStudioDialog(
        ctx: Context,
        onStyleSelected: (String) -> Unit,
        onSeekStyleSelected: (String) -> Unit,
        onThemeChanged: (() -> Unit)? = null
    ) {
        var activeTheme = MusicThemeManager.current(ctx)
        val dp = ctx.resources.displayMetrics.density
        val (dialog, card) = createStyledDialog(ctx, activeTheme, cancelable = true)

        val eyebrowTv = TextView(ctx).apply {
            text = "PLAYER & THEME STUDIO"
            textSize = 10.5f
            letterSpacing = 0.08f
            typeface = Typeface.MONOSPACE
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(activeTheme.accentColor)
        }
        val titleTv = TextView(ctx).apply {
            text = "Player UI & Theme Switcher"
            textSize = 18f
            setTypeface(null, Typeface.BOLD)
            setTextColor(activeTheme.primaryTextColor)
            setPadding(0, (2 * dp).toInt(), 0, (4 * dp).toInt())
        }
        val subTv = TextView(ctx).apply {
            text = "5 interactive player stages synced to your active Dark or Light theme."
            textSize = 11.5f
            setTextColor(activeTheme.mutedTextColor)
            setPadding(0, 0, 0, (10 * dp).toInt())
        }
        card.addView(eyebrowTv)
        card.addView(titleTv)
        card.addView(subTv)

        // Interactive Theme Binding & Dark/Light Bar
        val modeRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (8 * dp).toInt() }
        }
        val familyRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (10 * dp).toInt() }
        }

        val stageGridCol = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val ctrlLabelTv = TextView(ctx).apply {
            text = "Control Deck (Audio & Video)"
            textSize = 11.5f
            setTypeface(null, Typeface.BOLD)
            setPadding(0, (10 * dp).toInt(), 0, (6 * dp).toInt())
        }
        val ctrlRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        val seekLabelTv = TextView(ctx).apply {
            text = "Seekbar Style"
            textSize = 11.5f
            setTypeface(null, Typeface.BOLD)
            setPadding(0, (8 * dp).toInt(), 0, (6 * dp).toInt())
        }
        val seekRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (10 * dp).toInt() }
        }
        val doneBtn = TextView(ctx).apply {
            text = "Done"
            textSize = 13.5f
            gravity = Gravity.CENTER
            setTypeface(null, Typeface.BOLD)
            setPadding(0, (11 * dp).toInt(), 0, (11 * dp).toInt())
            setOnClickListener {
                MusicHaptics.confirm(it)
                dialog.dismiss()
            }
        }

        val stageDescriptions = mapOf(
            "nothing_dots" to "Dot matrix LED & dot track",
            "material_you" to "Full-bleed art & 3-pill deck",
            "vinyl_turntable" to "Spinning vinyl & tonearm",
            "arc_dial" to "Parabolic dial & live lyrics",
            "liquid_glass" to "Spatial frost & aura blur"
        )
        val ctrlIcons = mapOf(
            "auto" to "✦ Auto",
            "pill_expressive" to "▮▯▮ 3-Pill",
            "vertical_rail" to "⋮ Side Rail",
            "classic_dock" to "▬▬ Studio Deck",
            "dots_console" to "::: Dot Console"
        )
        val seekSpecs = listOf("m3_wavy" to "〰 Wavy", "m3_pill" to "▬ Pill", "apple_bar" to "― Smooth", "nothing_dots" to "•• Dots")

        fun rebuildSelectionUi() {
            activeTheme = MusicThemeManager.current(ctx)
            val sId = MusicThemeManager.getPlayerStyle(ctx)
            val cId = MusicThemeManager.getControlLayerStyle(ctx)
            val kId = MusicThemeManager.getSeekBarStyle(ctx)
            val layoutId = MusicThemeManager.getHomeLayout(ctx)
            val bound = MusicThemeManager.isThemeBoundToPlayer(ctx)

            // Live re-skin dialog container so Dark/Light switches visibly inside the popup itself
            card.background = when {
                activeTheme.isNothingMono -> DotGridCardDrawable(activeTheme.surfaceColor, activeTheme.strokeColor, activeTheme.primaryTextColor, 22f, dp)
                activeTheme.isGlass -> LiquidGlassDrawable(activeTheme, 26f, dp, highlighted = false, variant = GlassVariant.DIALOG, reducedTransparency = MusicThemeManager.isReducedTransparency(ctx))
                else -> MusicThemeManager.cardDrawable(activeTheme, 24f, dp, highlighted = false)
            }
            eyebrowTv.setTextColor(activeTheme.accentColor)
            titleTv.setTextColor(activeTheme.primaryTextColor)
            subTv.setTextColor(activeTheme.mutedTextColor)
            ctrlLabelTv.setTextColor(activeTheme.mutedTextColor)
            seekLabelTv.setTextColor(activeTheme.mutedTextColor)
            doneBtn.setTextColor(MusicThemeManager.ctaTextColor(activeTheme))
            doneBtn.background = MusicThemeManager.ctaDrawable(activeTheme, 15f, dp)

            // 1. Dark / Light + Bind-Theme interactive row
            modeRow.removeAllViews()
            listOf(false to "☾ Dark", true to "☀ Light").forEach { (wantLight, lbl) ->
                val isOn = activeTheme.isLight == wantLight
                modeRow.addView(TextView(ctx).apply {
                    text = lbl
                    textSize = 11.5f
                    gravity = Gravity.CENTER
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(if (isOn) MusicThemeManager.ctaTextColor(activeTheme) else activeTheme.primaryTextColor)
                    setPadding(0, (8 * dp).toInt(), 0, (8 * dp).toInt())
                    background = if (isOn) MusicThemeManager.ctaDrawable(activeTheme, 12f, dp)
                    else MusicThemeManager.expressiveSurfaceDrawable(activeTheme, 12f, dp, highlighted = false)
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = (6 * dp).toInt()
                    }
                    setOnClickListener {
                        MusicHaptics.confirm(it)
                        MusicThemeManager.clearCustomTheme(ctx)
                        MusicThemeManager.setAppearanceMode(ctx, if (wantLight) "light" else "dark")
                        rebuildSelectionUi()
                        onThemeChanged?.invoke()
                        onStyleSelected(MusicThemeManager.getPlayerStyle(ctx))
                    }
                })
            }
            modeRow.addView(TextView(ctx).apply {
                text = if (bound) "Bind Theme: ON" else "Bind Theme: OFF"
                textSize = 11f
                gravity = Gravity.CENTER
                setTypeface(null, Typeface.BOLD)
                setTextColor(if (bound) activeTheme.accentColor else activeTheme.mutedTextColor)
                setPadding((10 * dp).toInt(), (8 * dp).toInt(), (10 * dp).toInt(), (8 * dp).toInt())
                background = MusicThemeManager.expressiveSurfaceDrawable(activeTheme, 12f, dp, highlighted = bound)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
                setOnClickListener {
                    MusicHaptics.tick(it)
                    MusicThemeManager.setThemeBoundToPlayer(ctx, !bound)
                    rebuildSelectionUi()
                }
            })

            // 2. Theme Family quick sync row
            familyRow.removeAllViews()
            listOf(
                "nothing_os" to "DotMatrix OS",
                "material_you" to "Material UI",
                "liquid_glass" to "Liquid Glass"
            ).forEachIndexed { idx, (famId, famName) ->
                val isFam = layoutId == famId
                familyRow.addView(TextView(ctx).apply {
                    text = if (isFam) "$famName ✓" else famName
                    textSize = 11f
                    gravity = Gravity.CENTER
                    setTypeface(null, if (isFam) Typeface.BOLD else Typeface.NORMAL)
                    setTextColor(if (isFam) activeTheme.accentColor else activeTheme.primaryTextColor)
                    setPadding(0, (7 * dp).toInt(), 0, (7 * dp).toInt())
                    background = MusicThemeManager.expressiveSurfaceDrawable(activeTheme, 11f, dp, highlighted = isFam)
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (idx < 2) marginEnd = (6 * dp).toInt()
                    }
                    setOnClickListener {
                        MusicHaptics.confirm(it)
                        MusicThemeManager.clearCustomTheme(ctx)
                        MusicThemeManager.setHomeLayout(ctx, famId)
                        rebuildSelectionUi()
                        onThemeChanged?.invoke()
                        onStyleSelected(MusicThemeManager.getPlayerStyle(ctx))
                    }
                })
            }

            // 3. 5 Interactive Player Switcher Cards with Custom Mini Wireframe Previews
            stageGridCol.removeAllViews()
            MusicThemeManager.nowPlayingStyles.forEach { (id, label) ->
                val on = id == sId
                val rowCard = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding((10 * dp).toInt(), (8 * dp).toInt(), (12 * dp).toInt(), (8 * dp).toInt())
                    background = MusicThemeManager.expressiveSurfaceDrawable(activeTheme, 16f, dp, highlighted = on)
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = (8 * dp).toInt() }
                    setOnClickListener {
                        MusicHaptics.confirm(it)
                        MusicThemeManager.setPlayerStyle(ctx, id)
                        MusicThemeManager.setControlLayerStyle(ctx, "auto")
                        rebuildSelectionUi()
                        onThemeChanged?.invoke()
                        onStyleSelected(id)
                    }
                }
                rowCard.addView(StageMiniPreviewView(ctx, id, activeTheme, on).apply {
                    layoutParams = LinearLayout.LayoutParams((46 * dp).toInt(), (56 * dp).toInt()).apply {
                        marginEnd = (12 * dp).toInt()
                    }
                })
                val txtCol = LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                }
                txtCol.addView(TextView(ctx).apply {
                    text = label
                    textSize = 13.5f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(if (on) activeTheme.accentColor else activeTheme.primaryTextColor)
                })
                txtCol.addView(TextView(ctx).apply {
                    text = stageDescriptions[id] ?: "Studio Player"
                    textSize = 11f
                    setTextColor(activeTheme.mutedTextColor)
                })
                rowCard.addView(txtCol)
                rowCard.addView(TextView(ctx).apply {
                    text = if (on) "ACTIVE ✓" else "Switch"
                    textSize = 10.5f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(if (on) MusicThemeManager.ctaTextColor(activeTheme) else activeTheme.accentColor)
                    background = if (on) MusicThemeManager.ctaDrawable(activeTheme, 12f, dp)
                    else MusicThemeManager.pillDrawable(
                        ColorUtils.setAlphaComponent(activeTheme.accentColor, 26),
                        Color.TRANSPARENT,
                        12f,
                        dp
                    )
                    setPadding((10 * dp).toInt(), (5 * dp).toInt(), (10 * dp).toInt(), (5 * dp).toInt())
                })
                stageGridCol.addView(rowCard)
            }

            // 4. Control Deck Pills
            ctrlRow.removeAllViews()
            MusicThemeManager.controlLayerStyles.forEachIndexed { i, (layerId, layerLbl) ->
                val on = layerId == cId
                ctrlRow.addView(TextView(ctx).apply {
                    text = ctrlIcons[layerId] ?: layerLbl
                    textSize = 11.5f
                    setTypeface(null, if (on) Typeface.BOLD else Typeface.NORMAL)
                    setTextColor(if (on) MusicThemeManager.ctaTextColor(activeTheme) else activeTheme.primaryTextColor)
                    setPadding((12 * dp).toInt(), (8 * dp).toInt(), (12 * dp).toInt(), (8 * dp).toInt())
                    background = if (on) MusicThemeManager.ctaDrawable(activeTheme, 12f, dp)
                    else MusicThemeManager.expressiveSurfaceDrawable(activeTheme, 12f, dp, highlighted = false)
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { if (i < MusicThemeManager.controlLayerStyles.lastIndex) marginEnd = (7 * dp).toInt() }
                    setOnClickListener {
                        MusicHaptics.confirm(it)
                        MusicThemeManager.setControlLayerStyle(ctx, layerId)
                        rebuildSelectionUi()
                        onStyleSelected(MusicThemeManager.getPlayerStyle(ctx))
                    }
                })
            }

            // 5. Seekbar Pills
            seekRow.removeAllViews()
            seekSpecs.forEachIndexed { i, (seekId, lbl) ->
                val on = seekId == kId
                seekRow.addView(TextView(ctx).apply {
                    text = lbl
                    textSize = 11f
                    gravity = Gravity.CENTER
                    setTypeface(null, if (on) Typeface.BOLD else Typeface.NORMAL)
                    setTextColor(if (on) MusicThemeManager.ctaTextColor(activeTheme) else activeTheme.primaryTextColor)
                    setPadding(0, (8 * dp).toInt(), 0, (8 * dp).toInt())
                    background = if (on) MusicThemeManager.ctaDrawable(activeTheme, 12f, dp)
                    else MusicThemeManager.expressiveSurfaceDrawable(activeTheme, 12f, dp, highlighted = false)
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (i < seekSpecs.lastIndex) marginEnd = (6 * dp).toInt()
                    }
                    setOnClickListener {
                        MusicHaptics.tick(it)
                        MusicThemeManager.setSeekBarStyle(ctx, seekId)
                        rebuildSelectionUi()
                        onSeekStyleSelected(seekId)
                    }
                })
            }
        }

        card.addView(modeRow)
        card.addView(familyRow)

        val scroll = NestedScrollView(ctx).apply {
            isNestedScrollingEnabled = true
            isVerticalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (275 * dp).toInt()
            )
            addView(stageGridCol)
        }
        card.addView(scroll)
        card.addView(ctrlLabelTv)
        card.addView(HorizontalScrollView(ctx).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (2 * dp).toInt() }
            addView(ctrlRow)
        })
        card.addView(seekLabelTv)
        card.addView(seekRow)

        rebuildSelectionUi()

        card.addView(doneBtn)
        finalizeAndShow(dialog, card, ctx)
    }
}
