package com.dotmelo.music.ui

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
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
import com.dotmelo.music.music.LiquidGlassDrawable
import com.dotmelo.music.music.MusicHaptics
import com.dotmelo.music.music.MusicPlayerController
import com.dotmelo.music.music.MusicThemeManager
import com.dotmelo.music.utils.RemoteConfigAndPushManager
import com.google.android.material.loadingindicator.LoadingIndicator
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
        val contentScroll = androidx.core.widget.NestedScrollView(this).apply {
            isFillViewport = true
        }
        val centerCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding((24 * dp).toInt(), (36 * dp).toInt(), (24 * dp).toInt(), (36 * dp).toInt())
        }

        ViewCompat.setOnApplyWindowInsetsListener(centerCol) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding((24 * dp).toInt(), bars.top + (24 * dp).toInt(), (24 * dp).toInt(), bars.bottom + (24 * dp).toInt())
            insets
        }

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding((24 * dp).toInt(), (28 * dp).toInt(), (24 * dp).toInt(), (26 * dp).toInt())
            background = when {
                theme.isNothingMono -> DotGridCardDrawable(theme.surfaceColor, theme.accentColor, theme.primaryTextColor, 26f, dp)
                theme.isGlass -> LiquidGlassDrawable(theme, 28f, dp, highlighted = true)
                else -> MusicThemeManager.cardDrawable(theme, 28f, dp, highlighted = true)
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        val badgeIconWrap = FrameLayout(this).apply {
            background = MusicThemeManager.pillDrawable(
                ColorUtils.setAlphaComponent(theme.accentColor, if (theme.isLight) 28 else 46),
                ColorUtils.setAlphaComponent(theme.accentColor, 165),
                28f,
                dp
            )
            layoutParams = LinearLayout.LayoutParams((76 * dp).toInt(), (76 * dp).toInt()).apply {
                bottomMargin = (18 * dp).toInt()
            }
        }
        badgeIconWrap.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_dotwave_badge)
            layoutParams = FrameLayout.LayoutParams((52 * dp).toInt(), (52 * dp).toInt(), Gravity.CENTER)
        })
        card.addView(badgeIconWrap)

        card.addView(TextView(this).apply {
            text = if (isPreviewMode) "MAINTENANCE PREVIEW" else "SYSTEM // MAINTENANCE"
            textSize = 10.5f
            letterSpacing = 0.12f
            typeface = Typeface.MONOSPACE
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(MusicThemeManager.ctaTextColor(theme))
            background = MusicThemeManager.ctaDrawable(theme, 12f, dp)
            setPadding((12 * dp).toInt(), (5 * dp).toInt(), (12 * dp).toInt(), (5 * dp).toInt())
        })

        card.addView(TextView(this).apply {
            text = titleStr
            textSize = 22f
            gravity = Gravity.CENTER
            typeface = if (theme.isNothingMono) Typeface.MONOSPACE else Typeface.DEFAULT_BOLD
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(theme.primaryTextColor)
            setPadding(0, (16 * dp).toInt(), 0, (10 * dp).toInt())
        })

        card.addView(TextView(this).apply {
            text = messageStr
            textSize = 14.5f
            gravity = Gravity.CENTER
            setLineSpacing(5f * dp, 1f)
            setTextColor(theme.mutedTextColor)
            setPadding((4 * dp).toInt(), 0, (4 * dp).toInt(), (18 * dp).toInt())
        })

        card.addView(TextView(this).apply {
            text = "⏱  $etaStr"
            textSize = 12.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(theme.accentColor)
            background = MusicThemeManager.pillDrawable(
                ColorUtils.setAlphaComponent(theme.accentColor, if (theme.isLight) 20 else 36),
                ColorUtils.setAlphaComponent(theme.accentColor, 130),
                14f,
                dp
            )
            setPadding((16 * dp).toInt(), (8 * dp).toInt(), (16 * dp).toInt(), (8 * dp).toInt())
        })

        statusLoader = MusicThemeManager.createExpressiveLoader(this, theme, sizeDp = 40).apply {
            isVisible = false
            layoutParams = LinearLayout.LayoutParams((44 * dp).toInt(), (44 * dp).toInt()).apply {
                topMargin = (16 * dp).toInt()
            }
        }
        card.addView(statusLoader)

        statusHint = TextView(this).apply {
            text = ""
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(theme.mutedTextColor)
            isVisible = false
            setPadding(0, (8 * dp).toInt(), 0, 0)
        }
        card.addView(statusHint)

        retryBtn = TextView(this).apply {
            text = if (isPreviewMode) "Close Preview" else "↻ Check Server Status"
            textSize = 14f
            gravity = Gravity.CENTER
            setTypeface(null, Typeface.BOLD)
            setTextColor(MusicThemeManager.ctaTextColor(theme))
            background = MusicThemeManager.ctaDrawable(theme, 18f, dp)
            setPadding((22 * dp).toInt(), (13 * dp).toInt(), (22 * dp).toInt(), (13 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = (20 * dp).toInt() }
            setOnClickListener {
                MusicHaptics.confirm(it)
                if (isPreviewMode) {
                    finish()
                } else {
                    recheckMaintenanceStatus()
                }
            }
        }
        card.addView(retryBtn)

        card.addView(TextView(this).apply {
            text = "Check Releases on GitHub ↗"
            textSize = 12.5f
            gravity = Gravity.CENTER
            setTypeface(null, Typeface.BOLD)
            setTextColor(theme.primaryTextColor)
            background = MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 16f, dp)
            setPadding((18 * dp).toInt(), (11 * dp).toInt(), (18 * dp).toInt(), (11 * dp).toInt())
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

        centerCol.addView(card)
        contentScroll.addView(centerCol)
        root.addView(contentScroll)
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
        statusLoader.isVisible = true
        statusHint.isVisible = true
        statusHint.text = "Checking DotMelo status..."
        lifecycleScope.launch {
            val cfg = RemoteConfigAndPushManager.checkRemoteConfig(this@MaintenanceActivity, force = true)
            if (isFinishing || isDestroyed) return@launch
            statusLoader.isVisible = false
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
