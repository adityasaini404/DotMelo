package com.dotmelo.music.ui

import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import com.dotmelo.music.R
import com.dotmelo.music.music.DotGridCardDrawable
import com.dotmelo.music.music.MusicHaptics
import com.dotmelo.music.music.MusicPlayerController
import com.dotmelo.music.music.MusicThemeManager
import com.dotmelo.music.utils.RemoteConfigAndPushManager
import com.google.android.material.loadingindicator.LoadingIndicator
import com.google.android.material.progressindicator.LinearProgressIndicator
import kotlinx.coroutines.launch

/**
 * Dedicated Maintenance Gate displayed cleanly when the owner enables `maintenance.enabled = true`
 * inside `docs/app-config.json` (or launched in developer preview mode from Music Settings).
 */
class MaintenanceActivity : AppCompatActivity() {

    private var isPreviewMode: Boolean = false
    private lateinit var retryBtn: TextView
    private lateinit var statusLoader: LoadingIndicator
    private lateinit var statusHint: TextView

    companion object {
        private const val EXTRA_TITLE = "extra_maint_title"
        private const val EXTRA_MESSAGE = "extra_maint_message"
        private const val EXTRA_ETA = "extra_maint_eta"
        private const val EXTRA_PREVIEW = "extra_maint_preview"

        fun launch(
            context: Context,
            status: RemoteConfigAndPushManager.MaintenanceStatus,
            previewMode: Boolean = false
        ) {
            val intent = Intent(context, MaintenanceActivity::class.java).apply {
                putExtra(EXTRA_TITLE, status.title)
                putExtra(EXTRA_MESSAGE, status.message)
                putExtra(EXTRA_ETA, status.eta)
                putExtra(EXTRA_PREVIEW, previewMode)
                if (!previewMode) {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                }
            }
            context.startActivity(intent)
        }
    }

    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        isPreviewMode = intent.getBooleanExtra(EXTRA_PREVIEW, false)
        if (!isPreviewMode) {
            MusicPlayerController.stopAndClear()
        }

        val theme = MusicThemeManager.current(this)
        val dp = resources.displayMetrics.density

        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = theme.isLight
            isAppearanceLightNavigationBars = theme.isLight
        }

        val titleStr = intent.getStringExtra(EXTRA_TITLE).orEmpty()
            .ifBlank { "DotMelo is Under Maintenance" }
        val messageStr = intent.getStringExtra(EXTRA_MESSAGE).orEmpty()
            .ifBlank { "We are upgrading our music servers and streaming engine. Please try again after some hours!" }
        val etaStr = intent.getStringExtra(EXTRA_ETA).orEmpty()
            .ifBlank { "Back in a few hours" }

        val root = FrameLayout(this).apply {
            background = MusicThemeManager.screenBackgroundDrawable(theme)
        }
        // Subtle ambient Material glow orbs spanning full screen background
        val glowOrbTop = View(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(
                    ColorUtils.setAlphaComponent(theme.accentColor, if (theme.isLight) 42 else 68),
                    Color.TRANSPARENT
                )
            ).apply { shape = GradientDrawable.OVAL }
            layoutParams = FrameLayout.LayoutParams((360 * dp).toInt(), (360 * dp).toInt(), Gravity.TOP or Gravity.END).apply {
                topMargin = -(90 * dp).toInt()
                marginEnd = -(90 * dp).toInt()
            }
        }
        val glowOrbBottom = View(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(
                    ColorUtils.setAlphaComponent(theme.accentEndColor, if (theme.isLight) 34 else 52),
                    Color.TRANSPARENT
                )
            ).apply { shape = GradientDrawable.OVAL }
            layoutParams = FrameLayout.LayoutParams((340 * dp).toInt(), (340 * dp).toInt(), Gravity.BOTTOM or Gravity.START).apply {
                bottomMargin = -(110 * dp).toInt()
                marginStart = -(110 * dp).toInt()
            }
        }
        root.addView(glowOrbTop)
        root.addView(glowOrbBottom)

        val fullScreenPage = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = if (theme.isNothingMono) {
                DotGridCardDrawable(Color.TRANSPARENT, Color.TRANSPARENT, theme.primaryTextColor, 0f, dp)
            } else null
            setPadding((24 * dp).toInt(), (32 * dp).toInt(), (24 * dp).toInt(), (28 * dp).toInt())
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }

        ViewCompat.setOnApplyWindowInsetsListener(fullScreenPage) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding((24 * dp).toInt(), bars.top + (20 * dp).toInt(), (24 * dp).toInt(), bars.bottom + (24 * dp).toInt())
            insets
        }

        // Top Bar with DotMelo Brand Identity
        val topBrandRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        topBrandRow.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_dotwave_badge)
            layoutParams = LinearLayout.LayoutParams((34 * dp).toInt(), (34 * dp).toInt()).apply {
                marginEnd = (10 * dp).toInt()
            }
        })
        topBrandRow.addView(TextView(this).apply {
            text = if (theme.isNothingMono) "DOTMELO // SYSTEM" else "DotMelo Studio"
            textSize = 15.5f
            typeface = if (theme.isNothingMono) Typeface.MONOSPACE else Typeface.DEFAULT_BOLD
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(theme.primaryTextColor)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        topBrandRow.addView(TextView(this).apply {
            text = if (isPreviewMode) "PREVIEW" else "UPDATING"
            textSize = 10f
            letterSpacing = 0.1f
            typeface = Typeface.MONOSPACE
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(MusicThemeManager.ctaTextColor(theme))
            background = MusicThemeManager.ctaDrawable(theme, 12f, dp)
            setPadding((10 * dp).toInt(), (5 * dp).toInt(), (10 * dp).toInt(), (5 * dp).toInt())
        })
        fullScreenPage.addView(topBrandRow)

        fullScreenPage.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(1, 0, 1f)
        })

        // Animated Material 3 Expressive Morphing Icon + Breathing Halo Centerpiece
        val m3Tokens = MusicThemeManager.m3Tokens(theme)
        val centerHeroBox = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams((132 * dp).toInt(), (132 * dp).toInt()).apply {
                bottomMargin = (22 * dp).toInt()
            }
        }
        val haloPulse = View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(ColorUtils.setAlphaComponent(theme.accentColor, if (theme.isLight) 34 else 48))
                setStroke((1.5f * dp).toInt().coerceAtLeast(1), ColorUtils.setAlphaComponent(theme.accentColor, 145))
            }
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        centerHeroBox.addView(haloPulse)

        // Continuously Animated Material 3 Expressive LoadingIndicator
        statusLoader = MusicThemeManager.createExpressiveLoader(this, theme, sizeDp = 96).apply {
            isVisible = true
            layoutParams = FrameLayout.LayoutParams((96 * dp).toInt(), (96 * dp).toInt(), Gravity.CENTER)
        }
        centerHeroBox.addView(statusLoader)

        val centerEmblem = ImageView(this).apply {
            setImageResource(R.drawable.ic_dotwave_badge)
            layoutParams = FrameLayout.LayoutParams((36 * dp).toInt(), (36 * dp).toInt(), Gravity.CENTER)
        }
        centerHeroBox.addView(centerEmblem)
        fullScreenPage.addView(centerHeroBox)

        if (!MusicThemeManager.isReducedMotion(this)) {
            AnimatorSet().apply {
                playTogether(
                    ObjectAnimator.ofFloat(haloPulse, View.SCALE_X, 0.92f, 1.12f).apply {
                        repeatMode = ObjectAnimator.REVERSE
                        repeatCount = ObjectAnimator.INFINITE
                        duration = 1700L
                    },
                    ObjectAnimator.ofFloat(haloPulse, View.SCALE_Y, 0.92f, 1.12f).apply {
                        repeatMode = ObjectAnimator.REVERSE
                        repeatCount = ObjectAnimator.INFINITE
                        duration = 1700L
                    },
                    ObjectAnimator.ofFloat(haloPulse, View.ALPHA, 0.45f, 1f).apply {
                        repeatMode = ObjectAnimator.REVERSE
                        repeatCount = ObjectAnimator.INFINITE
                        duration = 1700L
                    },
                    ObjectAnimator.ofFloat(centerEmblem, View.ROTATION, -6f, 6f).apply {
                        repeatMode = ObjectAnimator.REVERSE
                        repeatCount = ObjectAnimator.INFINITE
                        duration = 2400L
                        interpolator = DecelerateInterpolator()
                    }
                )
                start()
            }
        }

        fullScreenPage.addView(TextView(this).apply {
            text = titleStr
            textSize = 26f
            gravity = Gravity.CENTER
            typeface = if (theme.isNothingMono) Typeface.MONOSPACE else Typeface.DEFAULT_BOLD
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(theme.primaryTextColor)
            setPadding((6 * dp).toInt(), 0, (6 * dp).toInt(), (10 * dp).toInt())
        })

        fullScreenPage.addView(TextView(this).apply {
            text = messageStr
            textSize = 15f
            gravity = Gravity.CENTER
            setLineSpacing(5f * dp, 1f)
            setTextColor(theme.mutedTextColor)
            setPadding((10 * dp).toInt(), 0, (10 * dp).toInt(), (20 * dp).toInt())
        })

        // Continuous Animated Material 3 Expressive Wavy Linear Progress Bar
        val waveProgress = LinearProgressIndicator(this).apply {
            isIndeterminate = true
            trackCornerRadius = (6 * dp).toInt()
            layoutParams = LinearLayout.LayoutParams((220 * dp).toInt(), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = (18 * dp).toInt()
            }
        }
        MusicThemeManager.styleLinearProgress(waveProgress, theme, dp, forceWavy = true)
        fullScreenPage.addView(waveProgress)

        fullScreenPage.addView(TextView(this).apply {
            text = "⏱  $etaStr"
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setTextColor(m3Tokens.onPrimaryContainer)
            background = MusicThemeManager.pillDrawable(
                m3Tokens.primaryContainer,
                ColorUtils.setAlphaComponent(theme.accentColor, 120),
                16f,
                dp
            )
            setPadding((18 * dp).toInt(), (9 * dp).toInt(), (18 * dp).toInt(), (9 * dp).toInt())
        })

        statusHint = TextView(this).apply {
            text = ""
            textSize = 12.5f
            gravity = Gravity.CENTER
            setTextColor(theme.mutedTextColor)
            isVisible = false
            setPadding(0, (12 * dp).toInt(), 0, 0)
        }
        fullScreenPage.addView(statusHint)

        fullScreenPage.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(1, 0, 1f)
        })

        retryBtn = TextView(this).apply {
            text = if (isPreviewMode) "Close Preview" else "↻ Check Server Status"
            textSize = 15f
            gravity = Gravity.CENTER
            setTypeface(null, Typeface.BOLD)
            setTextColor(MusicThemeManager.ctaTextColor(theme))
            background = MusicThemeManager.ctaDrawable(theme, 24f, dp)
            setPadding((22 * dp).toInt(), (15 * dp).toInt(), (22 * dp).toInt(), (15 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            setOnClickListener {
                MusicHaptics.confirm(it)
                if (isPreviewMode) {
                    finish()
                } else {
                    recheckMaintenanceStatus()
                }
            }
        }
        fullScreenPage.addView(retryBtn)

        fullScreenPage.addView(TextView(this).apply {
            text = "Check Releases on GitHub ↗"
            textSize = 13f
            gravity = Gravity.CENTER
            setTypeface(null, Typeface.BOLD)
            setTextColor(theme.primaryTextColor)
            background = MusicThemeManager.pillDrawable(
                ColorUtils.setAlphaComponent(theme.surfaceColor, if (theme.isLight) 240 else 200),
                theme.strokeColor,
                22f,
                dp
            )
            setPadding((18 * dp).toInt(), (13 * dp).toInt(), (18 * dp).toInt(), (13 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = (10 * dp).toInt() }
            setOnClickListener {
                MusicHaptics.tick(it)
                runCatching {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/adityasaini404/DotMelo/releases")))
                }
            }
        })

        root.addView(fullScreenPage)
        setContentView(root)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (isPreviewMode) {
                    finish()
                } else {
                    moveTaskToBack(true)
                }
            }
        })
    }

    private fun recheckMaintenanceStatus() {
        retryBtn.isEnabled = false
        retryBtn.alpha = 0.65f
        statusHint.isVisible = true
        statusHint.text = "Checking DotMelo status..."
        lifecycleScope.launch {
            val cfg = RemoteConfigAndPushManager.checkRemoteConfig(this@MaintenanceActivity, force = true)
            if (isFinishing || isDestroyed) return@launch
            retryBtn.isEnabled = true
            retryBtn.alpha = 1f
            if (cfg != null && !cfg.maintenance.enabled) {
                Toast.makeText(this@MaintenanceActivity, "DotMelo is back online!", Toast.LENGTH_SHORT).show()
                startActivity(
                    Intent(this@MaintenanceActivity, MainActivity::class.java).apply {
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                    }
                )
                finish()
            } else {
                statusHint.text = cfg?.maintenance?.eta?.let { "Still under maintenance • $it" }
                    ?: "Still under maintenance — please try again later."
            }
        }
    }
}
