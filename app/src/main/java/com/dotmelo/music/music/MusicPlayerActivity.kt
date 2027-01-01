package com.dotmelo.music.music

import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.annotation.SuppressLint
import android.app.AlertDialog
import android.app.PictureInPictureParams
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Rational
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.TextureView
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.appcompat.app.AppCompatActivity
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import com.dotmelo.music.player.PlayerMediaCache
import androidx.palette.graphics.Palette
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil.imageLoader
import coil.load
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.dotmelo.music.R
import com.dotmelo.music.databinding.ActivityMusicPlayerBinding
import com.dotmelo.music.download.OfflineDownloadManager
import com.dotmelo.music.ui.MainActivity
import com.dotmelo.music.utils.NetClient
import com.dotmelo.music.utils.RegionNetworkHelper
import com.google.android.material.bottomsheet.BottomSheetDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MusicPlayerActivity : AppCompatActivity() {

    private enum class StageMode { ARTWORK, LYRICS, QUEUE }

    private lateinit var binding: ActivityMusicPlayerBinding
    private lateinit var theme: MusicTheme
    private lateinit var queueAdapter: MusicTrackAdapter

    private var stageMode = StageMode.ARTWORK
    private var playerStyle = "nothing_dots"
    private var queueSheetAdapter: MusicTrackAdapter? = null
    private var queueSheetHeaderTv: TextView? = null
    private var queueSheetShufflePill: TextView? = null
    private var queueSheetRepeatPill: TextView? = null
    private var isDraggingQueueSheet = false
    private val triedBgUrls = mutableSetOf<String>()
    private var loadedArtUrl = ""
    private var isWideArtwork = false
    private var loadedLyricsTrackId = ""
    private var currentLyrics = LyricsData()
    private var preloadedStageLyricsTrackId = ""
    private var preloadedStageLyrics = LyricsData()
    private val lyricRows = mutableListOf<Pair<Long, TextView>>()
    private var userSeeking = false
    private var lyricsUserScrolled = false
    private var lastArtPlayingScale: Boolean? = null
    private var lastUiTrackId: String = ""
    private var lastUiPlaying: Boolean? = null
    private var lastUiBuffering: Boolean? = null
    private var lastUiVideoCount: Int = -1
    private var lastUiVideoSearching: Boolean? = null
    private var lastUiQueueSig: String = ""
    private var lastUiSeekStyle: String = ""
    private var lastUiSpeed: Float = -1f
    private var vinylAnimator: ObjectAnimator? = null
    private var playBtnSpinAnimator: ObjectAnimator? = null
    private var glowAnimator: AnimatorSet? = null
    private var float3dAnimator: AnimatorSet? = null
    private var lastAnimatedLyricIdx: Int = -1
    private val hideCenterOverlayRunnable = Runnable {
        binding.mpCenterPlayPauseOverlay.animate()
            .alpha(0f)
            .scaleX(0.84f)
            .scaleY(0.84f)
            .setDuration(260L)
            .setInterpolator(DecelerateInterpolator())
            .withEndAction {
                binding.mpCenterPlayPauseOverlay.visibility = View.GONE
            }
            .start()
    }

    private var isVideoMode = false
    private var isVideoFullscreen = false
    private var videoPlayer: ExoPlayer? = null
    private var activeVideoTrackId = ""
    private var selectedVideoOption: YouTubeNewPipeSource.VideoQualityOption? = null
    private var videoBgEnabled: Boolean = true
    private var bgVideoFrameRendered: Boolean = false
    private var bgVideoPlayer: ExoPlayer? = null
    private var detectedLetterboxScale: Float = 1.04f
    private val letterboxScanRunnable = Runnable { detectAndCropBakedLetterbox() }
    private var activeBgTrackId: String = ""
    private var activeBgVideoUrl: String = ""
    private var pendingBgResumeMs: Long = -1L
    private var bgReResolveTrackId: String = ""
    private var pendingStartInVideo = false
    private val videoHandler = Handler(Looper.getMainLooper())
    private val hideHudRunnable = Runnable {
        if (isVideoMode && !isInPictureInPictureModeNow()) {
            binding.mpVideoHud.animate().alpha(0f).setDuration(220L).withEndAction {
                binding.mpVideoHud.visibility = View.GONE
                binding.mpVideoHud.alpha = 1f
            }.start()
        }
    }
    private val videoTickRunnable = object : Runnable {
        override fun run() {
            val vp = videoPlayer
            if (isVideoMode && vp != null) {
                val dur = vp.duration.takeIf { it > 0 } ?: MusicPlayerController.state.value.durationMs.coerceAtLeast(1L)
                val pos = vp.currentPosition.coerceAtLeast(0L)
                binding.mpVidSeekBar.progress = ((pos * 1000L) / dur).toInt().coerceIn(0, 1000)
                binding.mpVidSeekBar.bufferedProgress = ((vp.bufferedPosition.coerceAtLeast(0L) * 1000L) / dur).toInt().coerceIn(0, 1000)
                binding.mpVidSeekBar.isPlayingActive = vp.isPlaying
                binding.mpVidElapsed.text = formatTimeMs(pos)
                binding.mpVidRemaining.text = formatTimeMs(dur)
                binding.mpVidPlayPauseIcon.setImageResource(
                    if (vp.isPlaying) R.drawable.ic_pause else R.drawable.ic_play_arrow_solid
                )
                videoHandler.postDelayed(this, 350L)
            }
        }
    }

    private var dynamicAccentTop: Int? = null
    private var dynamicAccentMid: Int? = null

    private val cinemaVideoResultLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { res ->
        val data = res.data
        if (data != null) {
            val pos = data.getLongExtra("exitPositionMs", -1L)
            val wasPlaying = data.getBooleanExtra("wasPlaying", false)
            if (pos >= 0L) {
                MusicPlayerController.returnFromVideoHandoff(pos, wasPlaying)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMusicPlayerBinding.inflate(layoutInflater)
        setContentView(binding.root)
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT

        MusicPlayerController.init(this)
        MusicLibraryStore.ensureLoaded(this)
        theme = MusicThemeManager.current(this)
        playerStyle = MusicThemeManager.getPlayerStyle(this)
        videoBgEnabled = MusicThemeManager.isVideoBgEnabled(this)
        pendingStartInVideo = intent?.getBooleanExtra("start_in_video", false) == true

        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                } else {
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
            }
        }
        @Suppress("DEPRECATION")
        window.statusBarColor = Color.TRANSPARENT
        @Suppress("DEPRECATION")
        window.navigationBarColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isStatusBarContrastEnforced = false
            window.isNavigationBarContrastEnforced = false
        }
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = theme.isLight
            isAppearanceLightNavigationBars = theme.isLight
        }

        applyInsets()
        setupQueueRecycler()
        applyPlayerStyleGeometry()
        applyDynamicThemeBackground()
        setupArtGestures()
        setupClicks()
        setStageMode(StageMode.ARTWORK)
        runEntranceChoreography()
        observePlayback()

        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (isVideoMode) {
                    exitVideoMode(resumeAudio = true)
                    return
                }
                if (stageMode == StageMode.LYRICS) {
                    setStageMode(StageMode.ARTWORK)
                    return
                }
                isEnabled = false
                onBackPressedDispatcher.onBackPressed()
            }
        })
    }

    private fun runEntranceChoreography() {
        if (MusicThemeManager.isReducedMotion(this)) return
        val dp = resources.displayMetrics.density
        val targets = listOf(
            binding.mpTopHeaderRow,
            binding.mpStageFrame,
            binding.mpMetaRow,
            binding.mpSeekBar,
            binding.mpPlayPauseBtn,
            binding.mpBottomActionsBar
        )
        targets.forEachIndexed { idx, v ->
            v.alpha = 0.55f
            v.translationY = 8f * dp
            v.animate()
                .alpha(1f)
                .translationY(0f)
                .setStartDelay(idx * 16L)
                .setDuration(145L)
                .setInterpolator(DecelerateInterpolator(1.6f))
                .start()
        }
    }

    private val springAttachedIds = mutableSetOf<Int>()

    private fun animateTapBounce(view: View) {
        if (MusicThemeManager.isReducedMotion(this) || springAttachedIds.contains(view.id)) return
        view.animate().cancel()
        view.animate()
            .scaleX(0.86f).scaleY(0.86f)
            .setDuration(75L)
            .withEndAction {
                view.animate()
                    .scaleX(1f).scaleY(1f)
                    .setDuration(170L)
                    .setInterpolator(OvershootInterpolator(2.1f))
                    .start()
            }.start()
    }

    private fun applyInsets() {
        val dp = resources.displayMetrics.density
        ViewCompat.setOnApplyWindowInsetsListener(binding.mpRoot) { v, insets ->
            val top = insets.getInsets(
                WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.displayCutout()
            ).top
            val bottom = insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom
            v.setPadding((20 * dp).toInt(), top + (8 * dp).toInt(), (20 * dp).toInt(), bottom + (28 * dp).toInt())
            insets
        }
        ViewCompat.requestApplyInsets(binding.mpRoot)
    }

    private fun openPlayerStyleStudio() {
        DotWaveDialogs.showPlayerStyleStudioDialog(
            ctx = this,
            onStyleSelected = { picked ->
                playerStyle = picked
                theme = MusicThemeManager.current(this)
                applyPlayerStyleGeometry()
                applyDynamicThemeBackground()
                setStageMode(stageMode)
            },
            onSeekStyleSelected = { nextSeek ->
                binding.mpSeekBar.seekStyle = nextSeek
            },
            onThemeChanged = {
                theme = MusicThemeManager.current(this)
                playerStyle = MusicThemeManager.getPlayerStyle(this)
                applyPlayerStyleGeometry()
                applyDynamicThemeBackground()
                setStageMode(stageMode)
            }
        )
    }

    private fun shortStyleBadge(id: String): String = when (id) {
        "vinyl_turntable" -> "◉ Turntable ▾"
        "arc_dial" -> "◠ Arc Horizon ▾"
        "material_you" -> "✿ Material 3 ▾"
        "liquid_glass" -> "◈ Liquid Glass ▾"
        else -> ":: Dot Console ▾"
    }

    private fun effectiveControlMode(): String =
        MusicThemeManager.resolvedControlLayer(this, playerStyle)

    private fun syncVolumeSliderFromSystem() {
        val am = getSystemService(AUDIO_SERVICE) as? android.media.AudioManager ?: return
        val maxVol = am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val curVol = am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC).coerceIn(0, maxVol)
        binding.mpVolumeSeekBar.max = maxVol
        if (binding.mpVolumeSeekBar.progress != curVol) {
            binding.mpVolumeSeekBar.progress = curVol
        }
    }

    override fun onKeyDown(keyCode: Int, event: android.view.KeyEvent?): Boolean {
        val handled = super.onKeyDown(keyCode, event)
        if (keyCode == android.view.KeyEvent.KEYCODE_VOLUME_UP || keyCode == android.view.KeyEvent.KEYCODE_VOLUME_DOWN) {
            binding.mpVolumeRow.postDelayed({ if (!isDestroyed) syncVolumeSliderFromSystem() }, 40L)
        }
        return handled
    }

    private fun applyPlayerStyleGeometry() {
        val dp = resources.displayMetrics.density
        val screenW = resources.displayMetrics.widthPixels
        val screenH = resources.displayMetrics.heightPixels
        binding.mpStyleSwitcherPill.text = shortStyleBadge(playerStyle)
        val ctrlMode = effectiveControlMode()
        val isTurntable = playerStyle == "vinyl_turntable"
        val isArcDial = playerStyle == "arc_dial"
        val isMaterial = playerStyle == "material_you"
        val isLiquidGlass = playerStyle == "liquid_glass"
        val isDotConsole = !isTurntable && !isArcDial && !isMaterial && !isLiquidGlass
        val onArtworkTab = stageMode == StageMode.ARTWORK
        val inArt = onArtworkTab && !bgVideoFrameRendered
        val useEdgeBleed = isArcDial || isMaterial || isLiquidGlass

        binding.mpTurntableVinylView.isVisible = isTurntable && inArt
        binding.mpEdgeBleedArtWrap.isVisible = useEdgeBleed && inArt
        applySmartArtworkFraming()
        binding.mpArcDialOverlay.isVisible = isArcDial && onArtworkTab
        binding.mpInlineLyricSnippet.isVisible = isTurntable && onArtworkTab

        val showRail = ctrlMode == "vertical_rail" && onArtworkTab
        val showPillDeck = ctrlMode == "pill_expressive" && onArtworkTab
        val showClassicDeck = !showRail && !showPillDeck

        binding.mpRightVerticalRail.isVisible = showRail
        binding.mpArcDialSeekBar.rightSafePaddingDp = if (showRail) 58f else 6f
        binding.mpTransportClassicRow.isVisible = showClassicDeck
        binding.mpBottomActionsBar.isVisible = showClassicDeck && stageMode != StageMode.LYRICS
        binding.mpTransportM3PillWrap.isVisible = showPillDeck
        binding.mpM3BottomSplitRow.isVisible = showPillDeck
        binding.mpNextUpBar.isVisible = showRail
        binding.mpVolumeRow.isVisible = (showRail || showPillDeck) && onArtworkTab
        binding.mpMetaRow.isVisible = stageMode != StageMode.LYRICS

        val showLinearSeek = !(isArcDial && onArtworkTab)
        binding.mpSeekBar.isVisible = showLinearSeek
        binding.mpElapsed.isVisible = showLinearSeek
        binding.mpRemaining.isVisible = showLinearSeek
        binding.mpSourcePill.isVisible = MusicThemeManager.isShowCodecBadge(this) && stageMode != StageMode.LYRICS

        // mpRightVerticalRail now lives inside mpStageFrame so bottom meta/mode rows keep clean full width
        binding.mpMetaRow.setPadding(0, 0, 0, 0)
        binding.mpModeStripRow.setPadding(0, 0, 0, 0)
        binding.mpArcDialOverlay.setPadding(0, 0, 0, (4 * dp).toInt())
        val lyricEndPad = if (isArcDial && showRail) (54 * dp).toInt() else 0
        binding.mpStageInlineLyricPrimary.setPadding(0, 0, lyricEndPad, 0)
        binding.mpStageInlineLyricSub.setPadding(0, 0, lyricEndPad, 0)

        binding.mpArtCard.isVisible = inArt && isDotConsole
        binding.mpVinylDiscWrap.isVisible = false
        binding.mpVoltInsightCard.isVisible = false
        binding.mpSpectrumWaveform.isVisible = false
        binding.mpNothingDotMatrix.isVisible = isDotConsole && inArt
        binding.mpArtGlow.isVisible = isDotConsole && inArt

        val stageSidePad = if (isDotConsole) (118 * dp).toInt() else ((if (showRail) 78 else 48) * dp).toInt()
        val maxHeightFrac = if (isDotConsole) 0.34f else 0.42f
        val minCardDp = if (isDotConsole) 196 else 238
        val fillCardSize = (screenW - stageSidePad)
            .coerceAtMost((screenH * maxHeightFrac).toInt())
            .coerceAtLeast((minCardDp * dp).toInt())

        binding.mpArtGlow.layoutParams = binding.mpArtGlow.layoutParams.apply {
            val glowSize = (fillCardSize * 1.15f).toInt()
            width = glowSize
            height = glowSize
        }

        val (playWdp, playHdp) = when {
            ctrlMode == "dots_console" || isDotConsole -> 62 to 62
            isMaterial -> 76 to 60
            else -> 64 to 64
        }
        binding.mpPlayPauseBtn.layoutParams = binding.mpPlayPauseBtn.layoutParams.apply {
            width = (playWdp * dp).toInt()
            height = (playHdp * dp).toInt()
        }

        binding.mpArtCard.rotation = 0f
        binding.mpArtCard.translationX = 0f
        binding.mpArtCard.translationY = 0f
        binding.mpArtCard.radius = when {
            isDotConsole -> 18f * dp
            else -> 28f * dp
        }
        binding.mpArtCard.strokeWidth = (1.6f * dp).toInt().coerceAtLeast(1)
        binding.mpArtCard.layoutParams = binding.mpArtCard.layoutParams.apply {
            width = fillCardSize
            height = fillCardSize
        }
    }

    private fun setupQueueRecycler() {
        queueAdapter = MusicTrackAdapter(
            items = emptyList(),
            onPlayClick = { _, pos ->
                val q = MusicPlayerController.state.value.queue
                if (q.isNotEmpty()) MusicPlayerController.playQueue(this, q, pos)
            },
            onLikeClick = { tr -> MusicPlayerController.toggleLike(this, tr) },
            onDownloadClick = { tr -> downloadTrack(tr) },
            onMoreClick = { tr -> showTrackQueueMenu(tr) }
        )
        binding.mpQueueRecycler.apply {
            layoutManager = LinearLayoutManager(this@MusicPlayerActivity)
            adapter = queueAdapter
        }
        val touchHelper = ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(
            ItemTouchHelper.UP or ItemTouchHelper.DOWN,
            ItemTouchHelper.LEFT or ItemTouchHelper.RIGHT
        ) {
            override fun onMove(
                rv: RecyclerView,
                vh: RecyclerView.ViewHolder,
                target: RecyclerView.ViewHolder
            ): Boolean {
                val from = vh.bindingAdapterPosition
                val to = target.bindingAdapterPosition
                if (from >= 0 && to >= 0) {
                    MusicPlayerController.moveQueueItem(from, to)
                    return true
                }
                return false
            }

            override fun onSwiped(vh: RecyclerView.ViewHolder, direction: Int) {
                val pos = vh.bindingAdapterPosition
                if (pos == MusicPlayerController.state.value.currentIndex) {
                    queueAdapter.notifyItemChanged(pos)
                    Toast.makeText(this@MusicPlayerActivity, "Currently playing track cannot be swiped away", Toast.LENGTH_SHORT).show()
                } else if (pos >= 0) {
                    MusicPlayerController.removeFromQueue(pos)
                }
            }
        })
        touchHelper.attachToRecyclerView(binding.mpQueueRecycler)
    }

    private fun showTrackQueueMenu(tr: MusicTrack) {
        val st = MusicPlayerController.state.value
        val idx = st.queue.indexOfFirst { it.id == tr.id }
        val opts = mutableListOf<Pair<String, () -> Unit>>(
            "Play Next" to { MusicPlayerController.enqueueNext(this, tr) },
            "Add to Playlist" to { showAddToPlaylistDialog(tr) }
        )
        if (idx >= 0 && idx != st.currentIndex) {
            opts.add("Remove from Queue" to { MusicPlayerController.removeFromQueue(idx) })
        }
        val dlgOpts = opts.mapIndexed { idx, (label, _) ->
            DotWaveDialogs.ChoiceOption(id = idx.toString(), title = label)
        }
        DotWaveDialogs.showSingleChoiceDialog(
            ctx = this,
            title = tr.title,
            subtitle = tr.artist,
            options = dlgOpts,
            selectedId = ""
        ) { chosen ->
            chosen.id.toIntOrNull()?.let { opts.getOrNull(it)?.second?.invoke() }
        }
    }

    private fun applyDynamicThemeBackground() {
        val isVideoActive = videoBgEnabled && bgVideoFrameRendered
        val baseTheme = MusicThemeManager.current(this)
        theme = if (isVideoActive && baseTheme.isLight) {
            baseTheme.copy(
                bgTopColor = Color.BLACK,
                bgBottomColor = Color.parseColor("#080A10"),
                surfaceColor = Color.parseColor("#11141C"),
                elevatedColor = Color.parseColor("#1C212E"),
                strokeColor = Color.parseColor("#38FFFFFF"),
                primaryTextColor = Color.WHITE,
                mutedTextColor = Color.parseColor("#CBD5E1"),
                isLight = false
            )
        } else {
            baseTheme
        }
        val dp = resources.displayMetrics.density
        val isTurntable = playerStyle == "vinyl_turntable" && !isVideoActive
        val isArcDial = playerStyle == "arc_dial" && !isVideoActive
        val isMaterial = playerStyle == "material_you" && !isVideoActive
        val isLiquidGlass = playerStyle == "liquid_glass" && !isVideoActive
        val isDotConsole = !isTurntable && !isArcDial && !isMaterial && !isLiquidGlass && !isVideoActive
        val reducedTrans = MusicThemeManager.isReducedTransparency(this)
        val ctrlMode = effectiveControlMode()
        val onDarkSurface = isVideoActive || !theme.isLight
        val primaryInk = if (onDarkSurface) {
            Color.WHITE
        } else {
            val refSurface = ColorUtils.blendARGB(theme.bgBottomColor, dynamicAccentTop ?: theme.accentColor, 0.14f)
            LiquidGlassSystem.ensureReadableForeground(refSurface, Color.WHITE, theme.primaryTextColor)
        }
        val mutedInk = if (onDarkSurface) Color.parseColor("#CBD5E1") else theme.mutedTextColor

        WindowCompat.getInsetsController(window, window.decorView).apply {
            val lightBars = !onDarkSurface
            isAppearanceLightStatusBars = lightBars
            isAppearanceLightNavigationBars = lightBars
        }

        val isFullBleed = !isVideoActive && !isTurntable && !isArcDial && !isMaterial &&
            (((isLiquidGlass || theme.isGlass) && stageMode != StageMode.ARTWORK) || (stageMode == StageMode.LYRICS && !theme.isNothingMono))
        binding.mpSeasonalOverlay.setEffect(
            MusicThemeManager.getSeasonalEffect(this),
            !onDarkSurface
        )
        binding.mpQueueContainer.background = when {
            stageMode != StageMode.QUEUE -> null
            isLiquidGlass || theme.isGlass -> LiquidGlassDrawable(theme, 24f, dp, highlighted = false, variant = GlassVariant.SHEET, reducedTransparency = reducedTrans)
            else -> MusicThemeManager.cardDrawable(theme, 22f, dp)
        }
        if (stageMode == StageMode.QUEUE) {
            binding.mpQueueContainer.setPadding((14 * dp).toInt(), (14 * dp).toInt(), (14 * dp).toInt(), (10 * dp).toInt())
        } else {
            binding.mpQueueContainer.setPadding(0, 0, 0, 0)
        }

        val cTop = dynamicAccentTop ?: ColorUtils.blendARGB(theme.bgTopColor, theme.accentColor, if (theme.isLight) 0.14f else 0.38f)
        val cMid = dynamicAccentMid ?: ColorUtils.blendARGB(theme.bgBottomColor, theme.accentEndColor, if (theme.isLight) 0.08f else 0.22f)

        binding.mpFullBleedWrap.isVisible = isFullBleed
        val showEdgeArtNow = (isArcDial || isMaterial || isLiquidGlass) && stageMode == StageMode.ARTWORK && !isVideoActive
        binding.mpEdgeBleedArtWrap.isVisible = showEdgeArtNow
        binding.mpTurntableVinylView.isVisible = isTurntable && stageMode == StageMode.ARTWORK && !isVideoActive
        if (showEdgeArtNow) {
            val vibColor = dynamicAccentTop ?: theme.accentColor
            val midColor = dynamicAccentMid ?: ColorUtils.blendARGB(vibColor, theme.accentEndColor, 0.45f)
            val bleedCanvas = if (theme.isLight) {
                ColorUtils.blendARGB(theme.bgBottomColor, vibColor, if (isLiquidGlass) 0.16f else 0.24f)
            } else {
                ColorUtils.blendARGB(theme.bgBottomColor, vibColor, if (isMaterial) 0.36f else if (isLiquidGlass) 0.32f else 0.28f)
            }
            binding.mpOuterRoot.setBackgroundColor(bleedCanvas)
            binding.mpRoot.setBackgroundColor(Color.TRANSPARENT)
            binding.mpEdgeBleedTopScrim.background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(
                    ColorUtils.setAlphaComponent(bleedCanvas, if (isLiquidGlass) (if (theme.isLight) 118 else 128) else (if (theme.isLight) 190 else 196)),
                    ColorUtils.setAlphaComponent(bleedCanvas, if (isLiquidGlass) 38 else if (theme.isLight) 95 else 96),
                    Color.TRANSPARENT
                )
            )
            // Multi-stop optical color-to-transparent liquid wash hiding any bottom seam while showcasing full-screen art
            val fadeStart = if (isLiquidGlass) 0.30f else if (isMaterial) 0.22f else 0.20f
            val solidCutoff = if (isLiquidGlass) 0.80f else if (isMaterial) 0.62f else 0.57f
            val midMist = ColorUtils.blendARGB(bleedCanvas, midColor, if (isLiquidGlass) 0.34f else 0.22f)
            binding.mpEdgeBleedFade.background = android.graphics.drawable.ShapeDrawable(
                android.graphics.drawable.shapes.RectShape()
            ).apply {
                shaderFactory = object : android.graphics.drawable.ShapeDrawable.ShaderFactory() {
                    override fun resize(width: Int, height: Int): Shader {
                        val h = height.coerceAtLeast(1).toFloat()
                        val span = solidCutoff - fadeStart
                        return android.graphics.LinearGradient(
                            0f, 0f, 0f, h,
                            intArrayOf(
                                Color.TRANSPARENT,
                                ColorUtils.setAlphaComponent(vibColor, if (isLiquidGlass) 16 else 28),
                                ColorUtils.setAlphaComponent(midMist, if (theme.isLight) 54 else 68),
                                ColorUtils.setAlphaComponent(bleedCanvas, 128),
                                ColorUtils.setAlphaComponent(bleedCanvas, 188),
                                ColorUtils.setAlphaComponent(bleedCanvas, 232),
                                bleedCanvas,
                                bleedCanvas
                            ),
                            floatArrayOf(
                                0f,
                                fadeStart,
                                fadeStart + span * 0.22f,
                                fadeStart + span * 0.45f,
                                fadeStart + span * 0.68f,
                                fadeStart + span * 0.86f,
                                solidCutoff,
                                1.0f
                            ),
                            Shader.TileMode.CLAMP
                        )
                    }
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val blurR = if (isLiquidGlass) 58f else 48f
                binding.mpEdgeBleedBackdrop.setRenderEffect(
                    RenderEffect.createBlurEffect(blurR, blurR, Shader.TileMode.CLAMP)
                )
            }
        } else if (isTurntable && stageMode == StageMode.ARTWORK && !isVideoActive) {
            val turntableCanvas = if (theme.isLight) theme.bgTopColor else ColorUtils.blendARGB(theme.bgTopColor, Color.parseColor("#111319"), 0.55f)
            binding.mpOuterRoot.setBackgroundColor(turntableCanvas)
            binding.mpRoot.background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.TRANSPARENT, ColorUtils.setAlphaComponent(theme.bgBottomColor, 185), theme.bgBottomColor)
            )
            binding.mpTurntableVinylView.isLightTheme = theme.isLight
            binding.mpTurntableVinylView.plinthSurfaceColor = theme.surfaceColor
            binding.mpTurntableVinylView.plinthStrokeColor = theme.strokeColor
            binding.mpTurntableVinylView.accentColor = theme.accentColor
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (isFullBleed) {
                val rBlur = if (stageMode == StageMode.LYRICS) 54f else 42f
                binding.mpFullBleedArt.setRenderEffect(RenderEffect.createBlurEffect(rBlur, rBlur, Shader.TileMode.CLAMP))
            } else {
                binding.mpFullBleedArt.setRenderEffect(null)
            }
        }
        if (isVideoActive) {
            binding.mpOuterRoot.setBackgroundColor(Color.BLACK)
            binding.mpRoot.setBackgroundColor(Color.TRANSPARENT)
            binding.mpNothingDotMatrix.applyTheme(theme)
        } else if (showEdgeArtNow || (isTurntable && stageMode == StageMode.ARTWORK)) {
            // Canvas background already layered above
        } else if (isFullBleed) {
            binding.mpRoot.setBackgroundColor(Color.TRANSPARENT)
            val topScrim = if (theme.isLight) {
                ColorUtils.setAlphaComponent(ColorUtils.blendARGB(theme.bgTopColor, cTop, 0.25f), 206)
            } else {
                Color.parseColor("#7A050812")
            }
            val midScrim = if (theme.isLight) {
                ColorUtils.setAlphaComponent(theme.bgBottomColor, 214)
            } else {
                ColorUtils.setAlphaComponent(cTop, if (stageMode == StageMode.LYRICS) 172 else 142)
            }
            val botScrim = if (theme.isLight) {
                ColorUtils.setAlphaComponent(theme.bgBottomColor, 242)
            } else {
                Color.parseColor("#EB04060B")
            }
            binding.mpFullBleedScrim.background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(topScrim, midScrim, botScrim)
            )
            binding.mpOuterRoot.setBackgroundColor(theme.bgBottomColor)
        } else if (isDotConsole) {
            binding.mpOuterRoot.setBackgroundColor(theme.bgTopColor)
            binding.mpRoot.background = MusicThemeManager.screenBackgroundDrawable(theme)
            binding.mpNothingDotMatrix.applyTheme(theme)
        } else {
            binding.mpOuterRoot.setBackgroundColor(theme.bgBottomColor)
            binding.mpRoot.background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(cTop, cMid, theme.bgBottomColor)
            )
        }

        binding.mpTopHandle.background = MusicThemeManager.pillDrawable(
            ColorUtils.setAlphaComponent(primaryInk, 68), Color.TRANSPARENT, 4f, dp
        )
        binding.mpBackBtn.imageTintList = ColorStateList.valueOf(primaryInk)
        binding.mpTopSegment.background = when {
            isLiquidGlass || theme.isGlass -> LiquidGlassDrawable(theme, 16f, dp, highlighted = false, variant = GlassVariant.PILL, reducedTransparency = reducedTrans)
            isDotConsole -> DotBorderDrawable(theme.surfaceColor, theme.strokeColor, 16f, dp, 1.3f, 3.0f)
            else -> MusicThemeManager.pillDrawable(
                ColorUtils.setAlphaComponent(theme.surfaceColor, if (theme.isLight) 235 else 185),
                ColorUtils.setAlphaComponent(theme.strokeColor, 155),
                16f,
                dp
            )
        }

        binding.mpTitle.setTextColor(primaryInk)
        binding.mpTitle.typeface = if (isDotConsole) Typeface.MONOSPACE else Typeface.DEFAULT_BOLD
        binding.mpTitle.isSelected = true
        binding.mpArtist.setTextColor(mutedInk)
        binding.mpElapsed.setTextColor(mutedInk)
        binding.mpElapsed.typeface = if (isDotConsole) Typeface.MONOSPACE else Typeface.DEFAULT
        binding.mpRemaining.setTextColor(mutedInk)
        binding.mpRemaining.typeface = if (isDotConsole) Typeface.MONOSPACE else Typeface.DEFAULT
        binding.mpStatusMid.setTextColor(theme.accentColor)
        binding.mpQueueHeader.setTextColor(primaryInk)
        binding.mpQueueClearBtn.background = MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 14f, dp)
        binding.mpQueueClearBtn.setTextColor(theme.accentColor)
        binding.mpPlayingFrom.isVisible = false

        val partySt = PartyRoomManager.roomState.value
        binding.mpStyleSwitcherPill.text = shortStyleBadge(playerStyle)
        binding.mpStyleSwitcherPill.background = when {
            isVideoActive -> MusicThemeManager.pillDrawable(Color.parseColor("#88000000"), ColorUtils.setAlphaComponent(theme.accentColor, 185), 17f, dp)
            isLiquidGlass || theme.isGlass -> LiquidGlassDrawable(theme, 17f, dp, highlighted = true, variant = GlassVariant.PILL, reducedTransparency = reducedTrans)
            isDotConsole -> DotBorderDrawable(theme.surfaceColor, theme.accentColor, 17f, dp, 1.4f, 3.0f)
            else -> MusicThemeManager.pillDrawable(
                ColorUtils.setAlphaComponent(theme.accentColor, if (theme.isLight) 24 else 38),
                ColorUtils.setAlphaComponent(theme.accentColor, 165),
                17f,
                dp
            )
        }
        binding.mpStyleSwitcherPill.setTextColor(primaryInk)

        binding.mpPartyBtn.text = if (partySt.active) "● #${partySt.roomCode}" else "✦ Party"
        binding.mpPartyBtn.background = when {
            partySt.active -> MusicThemeManager.ctaDrawable(theme, 17f, dp)
            isVideoActive -> MusicThemeManager.pillDrawable(Color.parseColor("#88000000"), Color.parseColor("#3DFFFFFF"), 17f, dp)
            isLiquidGlass || theme.isGlass -> LiquidGlassDrawable(theme, 17f, dp, highlighted = false, variant = GlassVariant.PILL, reducedTransparency = reducedTrans)
            else -> MusicThemeManager.pillDrawable(
                ColorUtils.setAlphaComponent(theme.surfaceColor, if (theme.isLight) 235 else 185),
                theme.strokeColor,
                17f,
                dp
            )
        }
        binding.mpPartyBtn.setTextColor(if (partySt.active) MusicThemeManager.ctaTextColor(theme) else primaryInk)

        binding.mpLyricsJumpBtn.background = MusicThemeManager.ctaDrawable(theme, 18f, dp)
        binding.mpLyricsJumpBtn.setTextColor(MusicThemeManager.ctaTextColor(theme))
        binding.mpLyricsCloseBtn.background = MusicThemeManager.pillDrawable(
            ColorUtils.setAlphaComponent(theme.surfaceColor, if (theme.isLight) 230 else 175),
            ColorUtils.setAlphaComponent(theme.strokeColor, 145),
            14f,
            dp
        )
        binding.mpLyricsDnaBtn.background = MusicThemeManager.pillDrawable(
            ColorUtils.setAlphaComponent(theme.accentColor, if (theme.isLight) 28 else 44),
            ColorUtils.setAlphaComponent(theme.accentColor, 155),
            14f,
            dp
        )
        binding.mpLyricsDnaBtn.setTextColor(if (onDarkSurface) Color.WHITE else theme.accentColor)

        val showGlassDeck = stageMode != StageMode.LYRICS && !isVideoActive &&
            !isTurntable && !isArcDial && !isMaterial && ctrlMode != "vertical_rail" && ctrlMode != "pill_expressive" &&
            ctrlMode != "dots_console" && !isDotConsole && (isLiquidGlass || theme.isGlass)
        binding.mpControlDeckCard.background = when {
            stageMode == StageMode.LYRICS || isVideoActive -> null
            isTurntable || isArcDial || isMaterial || ctrlMode == "vertical_rail" || ctrlMode == "pill_expressive" -> null
            isDotConsole || ctrlMode == "dots_console" -> MusicThemeManager.dotCardDrawable(theme, 20f, dp)
            isLiquidGlass || theme.isGlass -> LiquidGlassDrawable(theme, 28f, dp, highlighted = false, variant = GlassVariant.PLAYER_CONTROL, reducedTransparency = reducedTrans)
            else -> MusicThemeManager.cardDrawable(theme, 24f, dp)
        }
        LiquidGlassSystem.applyOpticalEdgeRefraction(
            binding.mpControlDeckCard,
            28f * dp,
            showGlassDeck && !reducedTrans,
            2.2f * dp
        )
        binding.mpDeckAudioLabLabel.setTextColor(primaryInk)
        binding.mpDeckAudioLabLabel.typeface = if (isDotConsole) Typeface.MONOSPACE else Typeface.DEFAULT_BOLD
        binding.mpBgVideoShimmer.cornerDp = when {
            isDotConsole -> 18f
            else -> 26f
        }
        binding.mpBgVideoShimmer.refreshThemeColors()
        binding.mpBgVideoLoadingPill.background = MusicThemeManager.pillDrawable(
            Color.parseColor("#CC07090E"),
            ColorUtils.setAlphaComponent(theme.accentColor, 190),
            16f,
            dp
        )

        // Uniform cohesive 14dp capsules for Mode Strip (Cinema / Video / Reels / Speed)
        val uniformCapsuleFill = ColorUtils.setAlphaComponent(theme.surfaceColor, if (theme.isLight) 232 else 186)
        val uniformCapsuleStroke = ColorUtils.setAlphaComponent(theme.strokeColor, 165)
        val useGlassPills = (isLiquidGlass || theme.isGlass) && !isVideoActive
        val videoShowing = videoBgEnabled && bgVideoFrameRendered
        binding.mpVideoSwitchBtn.background = if (useGlassPills) {
            LiquidGlassDrawable(theme, 14f, dp, highlighted = true, variant = GlassVariant.PILL, reducedTransparency = reducedTrans)
        } else {
            MusicThemeManager.pillDrawable(
                ColorUtils.setAlphaComponent(theme.accentColor, if (theme.isLight) 26 else 44),
                ColorUtils.setAlphaComponent(theme.accentColor, 165),
                14f,
                dp
            )
        }
        binding.mpVideoSwitchIcon.imageTintList = ColorStateList.valueOf(if (theme.isLight) theme.accentColor else Color.WHITE)
        binding.mpVideoSwitchText.setTextColor(if (theme.isLight) theme.accentColor else Color.WHITE)
        binding.mpVideoBgToggleBtn.background = when {
            videoShowing -> MusicThemeManager.ctaDrawable(theme, 14f, dp)
            useGlassPills -> LiquidGlassDrawable(theme, 14f, dp, highlighted = false, variant = GlassVariant.PILL, reducedTransparency = reducedTrans)
            else -> MusicThemeManager.pillDrawable(uniformCapsuleFill, uniformCapsuleStroke, 14f, dp)
        }
        binding.mpVideoBgToggleBtn.setTextColor(
            if (videoShowing) MusicThemeManager.ctaTextColor(theme) else primaryInk
        )
        binding.mpReelFlowBtn.background = if (useGlassPills) {
            LiquidGlassDrawable(theme, 14f, dp, highlighted = false, variant = GlassVariant.PILL, reducedTransparency = reducedTrans)
        } else {
            MusicThemeManager.pillDrawable(uniformCapsuleFill, uniformCapsuleStroke, 14f, dp)
        }
        binding.mpReelFlowBtn.imageTintList = ColorStateList.valueOf(primaryInk)
        binding.mpSpeedChip.background = if (useGlassPills) {
            LiquidGlassDrawable(theme, 14f, dp, highlighted = false, variant = GlassVariant.PILL, reducedTransparency = reducedTrans)
        } else {
            MusicThemeManager.pillDrawable(uniformCapsuleFill, uniformCapsuleStroke, 14f, dp)
        }
        binding.mpSpeedChip.setTextColor(primaryInk)

        binding.mpBgVideoScrim.background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(
                Color.parseColor("#66000000"),
                Color.parseColor("#24000000"),
                Color.parseColor("#30000000"),
                Color.parseColor("#9E000000"),
                Color.parseColor("#E0000000")
            )
        )
        binding.mpCenterPlayPauseOverlay.background = MusicThemeManager.pillDrawable(
            Color.parseColor("#9E000000"),
            Color.parseColor("#44FFFFFF"),
            38f,
            dp
        )
        binding.mpLyricsStylePill.background = MusicThemeManager.pillDrawable(
            uniformCapsuleFill,
            ColorUtils.setAlphaComponent(theme.accentColor, 145),
            14f,
            dp
        )
        binding.mpLyricsStylePill.setTextColor(primaryInk)
        binding.mpLyricsStylePill.text = "${lyricsStyleLabel(MusicThemeManager.getLyricsStyle(this))} ▾"

        binding.mpSeekBadgeLeft.background = MusicThemeManager.pillDrawable(
            Color.parseColor("#B30A0F1A"), ColorUtils.setAlphaComponent(theme.accentColor, 180), 18f, dp
        )
        binding.mpSeekBadgeRight.background = MusicThemeManager.pillDrawable(
            Color.parseColor("#B30A0F1A"), ColorUtils.setAlphaComponent(theme.accentColor, 180), 18f, dp
        )

        if (isTurntable || isArcDial) {
            binding.mpSourcePill.background = null
            binding.mpSourcePill.setTextColor(mutedInk)
        } else {
            binding.mpSourcePill.background = MusicThemeManager.pillDrawable(
                ColorUtils.setAlphaComponent(theme.accentColor, if (theme.isLight) 24 else 36),
                ColorUtils.setAlphaComponent(theme.accentColor, 120),
                11f,
                dp
            )
            binding.mpSourcePill.setTextColor(if (theme.isLight) theme.accentColor else primaryInk)
        }

        fun makeCircleActionBg() = if (isVideoActive) {
            MusicThemeManager.pillDrawable(Color.parseColor("#54000000"), Color.parseColor("#44FFFFFF"), 19f, dp)
        } else if (isLiquidGlass || theme.isGlass) {
            LiquidGlassDrawable(theme, 19f, dp, highlighted = false, variant = GlassVariant.BUTTON, reducedTransparency = reducedTrans)
        } else if (theme.isLight) {
            MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 19f, dp)
        } else {
            MusicThemeManager.pillDrawable(
                ColorUtils.setAlphaComponent(primaryInk, 24),
                ColorUtils.setAlphaComponent(primaryInk, 48),
                19f,
                dp
            )
        }
        binding.mpDownloadBtn.background = makeCircleActionBg()
        binding.mpDownloadBtn.imageTintList = ColorStateList.valueOf(primaryInk)
        binding.mpLikeBtn.background = makeCircleActionBg()
        binding.mpLikeBtn.imageTintList = ColorStateList.valueOf(primaryInk)
        binding.mpMoreBtn.background = makeCircleActionBg()
        binding.mpMoreBtn.imageTintList = ColorStateList.valueOf(primaryInk)
        binding.mpBackBtn.background = makeCircleActionBg()

        binding.mpArtCard.setCardBackgroundColor(theme.surfaceColor)
        binding.mpArtCard.radius = if (isDotConsole) 18f * dp else 28f * dp
        binding.mpArtCard.strokeColor = when {
            isDotConsole -> theme.accentColor
            isLiquidGlass || theme.isGlass -> if (theme.isLight) Color.parseColor("#EEFFFFFF") else Color.parseColor("#78FFFFFF")
            else -> ColorUtils.setAlphaComponent(dynamicAccentTop ?: theme.accentColor, 165)
        }
        val glowCenter = ColorUtils.setAlphaComponent(
            dynamicAccentTop ?: theme.accentColor,
            if (theme.isLight) 42 else if (isDotConsole) 40 else 118
        )
        binding.mpArtGlow.background = GradientDrawable().apply {
            gradientType = GradientDrawable.RADIAL_GRADIENT
            gradientRadius = 175f * dp
            colors = intArrayOf(glowCenter, Color.TRANSPARENT)
        }

        val useWavyPlayPause = MusicThemeManager.isWavyPlayPause(this)
        val playBg = when {
            ctrlMode == "dots_console" || isDotConsole -> DotBorderDrawable(
                fillColor = if (theme.isLight) Color.parseColor("#0A0A0C") else Color.WHITE,
                dotStrokeColor = theme.accentColor,
                radiusDp = 32f,
                density = dp,
                dotSizeDp = 2.2f,
                dotGapDp = 3.8f
            )
            theme.uiArchitecture == "material_you" || isMaterial ->
                if (useWavyPlayPause) PolygonCookieDrawable(theme.accentColor, sides = 12, indent = 0.07f)
                else MusicThemeManager.ctaDrawable(theme, 30f, dp)
            isLiquidGlass || theme.isGlass -> LiquidGlassDrawable(theme, 32f, dp, highlighted = true, variant = GlassVariant.BUTTON, reducedTransparency = reducedTrans)
            else -> GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(
                    ColorUtils.blendARGB(theme.accentColor, Color.WHITE, 0.18f),
                    theme.accentColor
                )
            ).apply {
                shape = GradientDrawable.OVAL
                setStroke((1.5f * dp).toInt().coerceAtLeast(1), Color.parseColor("#88FFFFFF"))
            }
        }
        binding.mpPlayPauseBtn.background = null
        binding.mpPlayPauseBg.background = playBg
        binding.mpPlayPauseIcon.imageTintList = ColorStateList.valueOf(
            when {
                ctrlMode == "dots_console" || isDotConsole -> if (theme.isLight) Color.WHITE else Color.BLACK
                isLiquidGlass || theme.isGlass -> primaryInk
                else -> MusicThemeManager.ctaTextColor(theme)
            }
        )

        binding.mpPrevBtn.imageTintList = ColorStateList.valueOf(primaryInk)
        binding.mpNextBtn.imageTintList = ColorStateList.valueOf(primaryInk)
        val (prevBg, nextBg) = when {
            ctrlMode == "dots_console" || isDotConsole -> DotBorderDrawable(Color.TRANSPARENT, theme.strokeColor, 23f, dp, 1.5f, 3.2f) to
                DotBorderDrawable(Color.TRANSPARENT, theme.strokeColor, 23f, dp, 1.5f, 3.2f)
            isMaterial || theme.uiArchitecture == "material_you" ->
                MusicThemeManager.pillDrawable(MusicThemeManager.m3Tokens(theme).secondaryContainer, Color.TRANSPARENT, 16f, dp) to
                MusicThemeManager.pillDrawable(MusicThemeManager.m3Tokens(theme).secondaryContainer, Color.TRANSPARENT, 16f, dp)
            isLiquidGlass || theme.isGlass -> LiquidGlassDrawable(theme, 23f, dp, highlighted = false, variant = GlassVariant.PLAYER_CONTROL, reducedTransparency = reducedTrans) to
                LiquidGlassDrawable(theme, 23f, dp, highlighted = false, variant = GlassVariant.PLAYER_CONTROL, reducedTransparency = reducedTrans)
            else -> null to null
        }
        binding.mpPrevBtn.background = prevBg
        binding.mpNextBtn.background = nextBg

        binding.mpSeekBar.seekStyle = when {
            isDotConsole || ctrlMode == "dots_console" -> "nothing_dots"
            isMaterial || ctrlMode == "pill_expressive" -> "m3_wavy"
            isLiquidGlass || isTurntable -> "apple_bar"
            else -> MusicThemeManager.getSeekBarStyle(this)
        }

        // Theme-bound Arc Dial, Vertical Rail, M3 3-Pill Deck, Volume Slider & Next-Up Bar
        val onLightCanvas = !onDarkSurface
        binding.mpArcDialSeekBar.activeColor = theme.accentColor
        binding.mpArcDialSeekBar.trackColor = ColorUtils.setAlphaComponent(primaryInk, if (onLightCanvas) 42 else 58)
        binding.mpArcDialSeekBar.labelColor = primaryInk
        binding.mpStageInlineLyricPrimary.setTextColor(primaryInk)
        binding.mpStageInlineLyricSub.setTextColor(mutedInk)
        binding.mpInlineLyricSnippet.setTextColor(if (onLightCanvas) theme.accentColor else primaryInk)

        val railCircleFill = if (onLightCanvas) {
            ColorUtils.setAlphaComponent(theme.surfaceColor, 224)
        } else {
            ColorUtils.setAlphaComponent(Color.WHITE, 32)
        }
        val railCircleStroke = if (onLightCanvas) theme.strokeColor else Color.parseColor("#3DFFFFFF")
        listOf(
            binding.mpRailStageBtn,
            binding.mpRailMoreBtn,
            binding.mpRailLikeBtn,
            binding.mpRailPrevBtn,
            binding.mpRailPlayBtn,
            binding.mpRailNextBtn
        ).forEachIndexed { rIdx, btn ->
            btn.background = if (isLiquidGlass || theme.isGlass) {
                LiquidGlassDrawable(theme, 22f, dp, highlighted = rIdx == 4, variant = GlassVariant.PLAYER_CONTROL, reducedTransparency = reducedTrans)
            } else {
                MusicThemeManager.pillDrawable(
                    if (rIdx == 4) theme.accentColor else railCircleFill,
                    if (rIdx == 4) theme.accentColor else railCircleStroke,
                    22f,
                    dp
                )
            }
            if (rIdx != 2) {
                btn.imageTintList = ColorStateList.valueOf(
                    if (rIdx == 4 && !(isLiquidGlass || theme.isGlass)) MusicThemeManager.ctaTextColor(theme) else primaryInk
                )
            }
        }

        // M3 Expressive Giant 3-Pill Transport + Bottom Split Row bound strictly to active Light/Dark tokens
        val m3 = MusicThemeManager.m3Tokens(theme)
        binding.mpM3PrevBtn.background = MusicThemeManager.pillDrawable(
            m3.secondaryContainer,
            ColorUtils.setAlphaComponent(m3.outlineVariant, 90),
            30f,
            dp
        )
        binding.mpM3PrevBtn.imageTintList = ColorStateList.valueOf(m3.onSecondaryContainer)
        binding.mpM3NextBtn.background = MusicThemeManager.pillDrawable(
            m3.secondaryContainer,
            ColorUtils.setAlphaComponent(m3.outlineVariant, 90),
            30f,
            dp
        )
        binding.mpM3NextBtn.imageTintList = ColorStateList.valueOf(m3.onSecondaryContainer)
        binding.mpM3PlayBtn.background = MusicThemeManager.pillDrawable(
            theme.accentColor,
            Color.TRANSPARENT,
            30f,
            dp
        )
        binding.mpM3PlayIcon.imageTintList = ColorStateList.valueOf(MusicThemeManager.ctaTextColor(theme))

        binding.mpM3LyricsCircleBtn.background = MusicThemeManager.pillDrawable(m3.surfaceContainerHigh, m3.outlineVariant, 21f, dp)
        binding.mpM3LyricsCircleBtn.imageTintList = ColorStateList.valueOf(primaryInk)
        binding.mpM3QueueCircleBtn.background = MusicThemeManager.pillDrawable(m3.surfaceContainerHigh, m3.outlineVariant, 21f, dp)
        binding.mpM3QueueCircleBtn.imageTintList = ColorStateList.valueOf(primaryInk)
        syncM3SplitButtons(MusicPlayerController.state.value, dp)

        val volActiveTint = if (onLightCanvas) theme.accentColor else Color.WHITE
        val volTrackTint = ColorUtils.setAlphaComponent(primaryInk, 46)
        binding.mpVolumeSeekBar.progressTintList = ColorStateList.valueOf(volActiveTint)
        binding.mpVolumeSeekBar.thumbTintList = ColorStateList.valueOf(volActiveTint)
        binding.mpVolumeSeekBar.progressBackgroundTintList = ColorStateList.valueOf(volTrackTint)
        binding.mpVolLowIcon.imageTintList = ColorStateList.valueOf(mutedInk)
        binding.mpVolHighIcon.imageTintList = ColorStateList.valueOf(mutedInk)

        binding.mpNextUpLabel.setTextColor(mutedInk)
        binding.mpNextUpTitle.setTextColor(primaryInk)
        binding.mpNextUpAddBtn.imageTintList = ColorStateList.valueOf(mutedInk)
        binding.mpNextUpLyricsBtn.imageTintList = ColorStateList.valueOf(mutedInk)
        binding.mpNextUpQueueBtn.imageTintList = ColorStateList.valueOf(mutedInk)

        binding.mpDownloadBtn.isVisible = MusicPlayerController.state.value.currentTrack?.localUri.isNullOrBlank()
        binding.mpLikeBtn.isVisible = ctrlMode != "vertical_rail" || stageMode != StageMode.ARTWORK

        // Style Fullscreen Video HUD Overlay Buttons matching Control Layer Style
        val vidPlayLP = binding.mpVidPlayPauseBtn.layoutParams
        when (ctrlMode) {
            "pill_expressive" -> {
                vidPlayLP.width = (88 * dp).toInt()
                vidPlayLP.height = (58 * dp).toInt()
                binding.mpVidPlayPauseBtn.background = MusicThemeManager.pillDrawable(theme.accentColor, Color.parseColor("#66FFFFFF"), 29f, dp)
                binding.mpVidPrevBtn.background = MusicThemeManager.pillDrawable(Color.parseColor("#881B2230"), Color.parseColor("#44FFFFFF"), 24f, dp)
                binding.mpVidNextBtn.background = MusicThemeManager.pillDrawable(Color.parseColor("#881B2230"), Color.parseColor("#44FFFFFF"), 24f, dp)
                binding.mpVidSeekBar.seekStyle = "m3_wavy"
            }
            "dots_console" -> {
                vidPlayLP.width = (68 * dp).toInt()
                vidPlayLP.height = (68 * dp).toInt()
                binding.mpVidPlayPauseBtn.background = DotBorderDrawable(Color.parseColor("#D71921"), Color.WHITE, 34f, dp, 2f, 3.6f)
                binding.mpVidPrevBtn.background = DotBorderDrawable(Color.parseColor("#66000000"), Color.parseColor("#88FFFFFF"), 26f, dp, 1.5f, 3.2f)
                binding.mpVidNextBtn.background = DotBorderDrawable(Color.parseColor("#66000000"), Color.parseColor("#88FFFFFF"), 26f, dp, 1.5f, 3.2f)
                binding.mpVidSeekBar.seekStyle = "nothing_dots"
            }
            else -> {
                vidPlayLP.width = (68 * dp).toInt()
                vidPlayLP.height = (68 * dp).toInt()
                binding.mpVidPlayPauseBtn.background = MusicThemeManager.ctaDrawable(theme, 34f, dp)
                binding.mpVidPrevBtn.background = MusicThemeManager.pillDrawable(Color.parseColor("#55000000"), Color.parseColor("#33FFFFFF"), 26f, dp)
                binding.mpVidNextBtn.background = MusicThemeManager.pillDrawable(Color.parseColor("#55000000"), Color.parseColor("#33FFFFFF"), 26f, dp)
                binding.mpVidSeekBar.seekStyle = "apple_bar"
            }
        }
        binding.mpVidPlayPauseBtn.layoutParams = vidPlayLP
        binding.mpVidPlayPauseIcon.imageTintList = ColorStateList.valueOf(MusicThemeManager.ctaTextColor(theme))
        binding.mpBottomActionsBar.background = when {
            stageMode == StageMode.LYRICS -> null
            isMaterial -> MusicThemeManager.pillDrawable(m3.primaryContainer, Color.TRANSPARENT, 20f, dp)
            isLiquidGlass || theme.isGlass -> LiquidGlassDrawable(theme, 20f, dp, highlighted = false, variant = GlassVariant.PILL, reducedTransparency = reducedTrans)
            else -> null
        }

        binding.mpLyricsFrame.background = null
        val padLyr = if (stageMode == StageMode.LYRICS) (2 * dp).toInt() else 0
        binding.mpLyricsFrame.setPadding(padLyr, 0, padLyr, 0)
        binding.mpLyricsMiniTrackCard.background = when {
            isDotConsole -> DotBorderDrawable(theme.elevatedColor, theme.strokeColor, 16f, dp, 1.3f, 3.0f)
            isLiquidGlass || theme.isGlass -> LiquidGlassDrawable(theme, 18f, dp, highlighted = false, variant = GlassVariant.SURFACE, reducedTransparency = reducedTrans)
            onDarkSurface -> MusicThemeManager.pillDrawable(Color.parseColor("#58000000"), Color.parseColor("#36FFFFFF"), 18f, dp)
            else -> MusicThemeManager.pillDrawable(ColorUtils.setAlphaComponent(theme.surfaceColor, 224), theme.strokeColor, 18f, dp)
        }
        binding.mpLyricsTrackTitle.setTextColor(primaryInk)
        binding.mpLyricsTrackSub.setTextColor(mutedInk)
        binding.mpLyricsCopyAllBtn.background = MusicThemeManager.pillDrawable(
            ColorUtils.setAlphaComponent(theme.accentColor, if (theme.isLight) 28 else 165),
            ColorUtils.setAlphaComponent(theme.accentColor, 120),
            13f,
            dp
        )
        binding.mpLyricsCopyAllBtn.setTextColor(
            if (theme.isLight) theme.accentColor else MusicThemeManager.ctaTextColor(theme)
        )
        binding.mpLyricsCloseBtn.setTextColor(primaryInk)

        binding.mpSeekBar.activeColor = theme.accentColor
        binding.mpSeekBar.trackColor = ColorUtils.setAlphaComponent(primaryInk, 48)
        binding.mpSeekBar.thumbColor = when {
            isDotConsole -> primaryInk
            theme.isLight -> theme.accentColor
            else -> Color.WHITE
        }
        binding.mpRepeatOneDot.background = MusicThemeManager.pillDrawable(theme.accentColor, Color.TRANSPARENT, 7f, dp)

        binding.mpBottomQueueBtn.imageTintList = ColorStateList.valueOf(primaryInk)
        binding.mpBottomLyricsBtn.imageTintList = ColorStateList.valueOf(primaryInk)
        binding.mpCenterToolPill.background = if (isLiquidGlass || theme.isGlass) {
            LiquidGlassDrawable(theme, 17f, dp, highlighted = false)
        } else {
            MusicThemeManager.pillDrawable(
                if (isVideoActive) Color.parseColor("#88000000") else theme.elevatedColor,
                if (isVideoActive) Color.parseColor("#38FFFFFF") else theme.strokeColor,
                17f,
                dp
            )
        }
        binding.mpBottomEqBtn.imageTintList = ColorStateList.valueOf(primaryInk)
        binding.mpBottomTimerBtn.imageTintList = ColorStateList.valueOf(primaryInk)
        binding.mpCenterToolDivider.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(theme.accentColor)
        }
        binding.mpQueueRadioPill.background = MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 16f, dp)
        binding.mpQueueRadioPill.setTextColor(primaryInk)

        updateSegmentPillsUi()
        val isShowingBgVideo = videoBgEnabled && !isVideoMode && bgVideoFrameRendered && bgVideoPlayer != null
        updateTopAndModeChrome(isShowingBgVideo)
        if (isShowingBgVideo) {
            applyVideoLayerVisualChrome(dp)
        }
    }

    private fun updateTopAndModeChrome(isShowingBgVideo: Boolean) {
        val st = MusicPlayerController.state.value
        val hasVideoCandidate = st.currentTrack?.localUri.isNullOrBlank()
        val isLyricsFullscreen = stageMode == StageMode.LYRICS
        binding.mpTopHandle.isVisible = !isShowingBgVideo && !isLyricsFullscreen
        binding.mpTopHeaderRow.isVisible = !isLyricsFullscreen
        // Keep stage & vinyl platter unobstructed on ARTWORK; show segment pills in Queue view
        binding.mpTopSegment.isVisible = !isLyricsFullscreen && stageMode == StageMode.QUEUE
        binding.mpModeStripRow.isVisible = !isLyricsFullscreen
        binding.mpPlayingFrom.isVisible = false
        binding.mpBackBtn.isVisible = !isLyricsFullscreen

        binding.mpVideoSwitchBtn.isVisible = !isShowingBgVideo && !isLyricsFullscreen && hasVideoCandidate
        binding.mpReelFlowBtn.isVisible = !isLyricsFullscreen
        binding.mpVideoBgToggleBtn.isVisible = !isLyricsFullscreen && hasVideoCandidate
    }

    private fun applyVideoLayerVisualChrome(dp: Float) {
        binding.mpOuterRoot.setBackgroundColor(Color.BLACK)
        binding.mpRoot.setBackgroundColor(Color.TRANSPARENT)
        binding.mpBgVideoWrap.isVisible = true
        binding.mpFullBleedWrap.isVisible = false
        binding.mpLyricsFrame.background = null
        val ctrlMode = effectiveControlMode()
        binding.mpControlDeckCard.background = when {
            stageMode == StageMode.LYRICS -> null
            ctrlMode == "vertical_rail" || ctrlMode == "pill_expressive" -> null
            ctrlMode == "dots_console" || playerStyle == "nothing_dots" ->
                DotGridCardDrawable(Color.parseColor("#A6050507"), theme.accentColor, Color.WHITE, 22f, dp)
            playerStyle == "liquid_glass" || theme.isGlass ->
                LiquidGlassDrawable(theme.copy(isLight = false), 26f, dp, highlighted = false)
            else -> GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.parseColor("#78090C14"), Color.parseColor("#B8050609"))
            ).apply {
                cornerRadius = 26f * dp
                setStroke((1f * dp).toInt().coerceAtLeast(1), Color.parseColor("#38FFFFFF"))
            }
        }
        binding.mpDeckAudioLabLabel.setTextColor(Color.WHITE)
        val partyOn = PartyRoomManager.roomState.value.active
        binding.mpStyleSwitcherPill.text = shortStyleBadge(playerStyle)
        binding.mpStyleSwitcherPill.background = MusicThemeManager.pillDrawable(
            Color.parseColor("#88000000"), ColorUtils.setAlphaComponent(theme.accentColor, 185), 17f, dp
        )
        binding.mpStyleSwitcherPill.setTextColor(Color.WHITE)
        binding.mpPartyBtn.background = if (partyOn) {
            MusicThemeManager.ctaDrawable(theme, 17f, dp)
        } else {
            MusicThemeManager.pillDrawable(Color.parseColor("#88000000"), Color.parseColor("#3DFFFFFF"), 17f, dp)
        }
        binding.mpPartyBtn.setTextColor(if (partyOn) MusicThemeManager.ctaTextColor(theme) else Color.WHITE)
        binding.mpPlayingFrom.isVisible = false
        binding.mpTitle.setTextColor(Color.WHITE)
        binding.mpArtist.setTextColor(Color.parseColor("#E2E8F0"))
        binding.mpSourcePill.setTextColor(Color.WHITE)
        binding.mpSpeedChip.setTextColor(Color.WHITE)
        binding.mpSpeedChip.background = MusicThemeManager.pillDrawable(
            Color.parseColor("#88000000"), Color.parseColor("#3DFFFFFF"), 14f, dp
        )
        binding.mpVideoSwitchBtn.background = MusicThemeManager.pillDrawable(
            Color.parseColor("#88000000"), ColorUtils.setAlphaComponent(theme.accentColor, 165), 14f, dp
        )
        binding.mpTopSegment.background = MusicThemeManager.pillDrawable(
            Color.parseColor("#88000000"), Color.parseColor("#3DFFFFFF"), 16f, dp
        )
        binding.mpCenterToolPill.background = MusicThemeManager.pillDrawable(
            Color.parseColor("#88000000"), Color.parseColor("#3DFFFFFF"), 17f, dp
        )
        binding.mpBottomActionsBar.background = if (stageMode == StageMode.LYRICS) null else MusicThemeManager.pillDrawable(
            Color.parseColor("#88000000"), Color.parseColor("#2BFFFFFF"), 20f, dp
        )
        val glassAction = MusicThemeManager.pillDrawable(
            Color.parseColor("#88000000"), Color.parseColor("#3DFFFFFF"), 19f, dp
        )
        binding.mpDownloadBtn.background = glassAction
        binding.mpLikeBtn.background = glassAction.constantState?.newDrawable()?.mutate() ?: glassAction
        binding.mpMoreBtn.background = glassAction.constantState?.newDrawable()?.mutate() ?: glassAction
        binding.mpReelFlowBtn.background = MusicThemeManager.pillDrawable(Color.parseColor("#88000000"), Color.parseColor("#3DFFFFFF"), 14f, dp)
        binding.mpBackBtn.background = MusicThemeManager.pillDrawable(
            Color.parseColor("#78000000"), Color.parseColor("#38FFFFFF"), 19f, dp
        )
        binding.mpElapsed.setTextColor(Color.parseColor("#E2E8F0"))
        binding.mpRemaining.setTextColor(Color.parseColor("#E2E8F0"))
        binding.mpBackBtn.imageTintList = ColorStateList.valueOf(Color.WHITE)
        binding.mpPrevBtn.imageTintList = ColorStateList.valueOf(Color.WHITE)
        binding.mpNextBtn.imageTintList = ColorStateList.valueOf(Color.WHITE)
        binding.mpDownloadBtn.imageTintList = ColorStateList.valueOf(Color.WHITE)
        binding.mpMoreBtn.imageTintList = ColorStateList.valueOf(Color.WHITE)
        binding.mpReelFlowBtn.imageTintList = ColorStateList.valueOf(Color.WHITE)
        binding.mpBottomQueueBtn.imageTintList = ColorStateList.valueOf(Color.WHITE)
        binding.mpBottomLyricsBtn.imageTintList = ColorStateList.valueOf(Color.WHITE)
        binding.mpBottomEqBtn.imageTintList = ColorStateList.valueOf(Color.WHITE)
        binding.mpBottomTimerBtn.imageTintList = ColorStateList.valueOf(Color.WHITE)
        if (ctrlMode == "dots_console" || playerStyle == "nothing_dots") {
            binding.mpPlayPauseBg.background = DotBorderDrawable(Color.WHITE, Color.parseColor("#D71921"), 32f, dp, 2f, 3.6f)
            binding.mpPlayPauseIcon.imageTintList = ColorStateList.valueOf(Color.BLACK)
        } else if (playerStyle == "material_you" || ctrlMode == "pill_expressive") {
            binding.mpPlayPauseBg.background = PolygonCookieDrawable(theme.accentColor, sides = 12, indent = 0.07f)
            binding.mpPlayPauseIcon.imageTintList = ColorStateList.valueOf(MusicThemeManager.ctaTextColor(theme))
        } else {
            binding.mpPlayPauseBg.background = MusicThemeManager.ctaDrawable(theme, 32f, dp)
            binding.mpPlayPauseIcon.imageTintList = ColorStateList.valueOf(MusicThemeManager.ctaTextColor(theme))
        }
        binding.mpLyricsStylePill.background = MusicThemeManager.pillDrawable(
            Color.parseColor("#99000000"), ColorUtils.setAlphaComponent(theme.accentColor, 180), 14f, dp
        )
        binding.mpLyricsStylePill.setTextColor(Color.WHITE)
        binding.mpSeekBar.seekStyle = when {
            ctrlMode == "dots_console" || playerStyle == "nothing_dots" -> "nothing_dots"
            ctrlMode == "pill_expressive" || playerStyle == "material_you" -> "m3_wavy"
            else -> MusicThemeManager.getSeekBarStyle(this)
        }
        binding.mpSeekBar.activeColor = theme.accentColor
        binding.mpSeekBar.trackColor = Color.parseColor("#55FFFFFF")
        binding.mpSeekBar.thumbColor = Color.WHITE
        binding.mpArcDialSeekBar.activeColor = Color.WHITE
        binding.mpArcDialSeekBar.trackColor = Color.parseColor("#55FFFFFF")
        binding.mpArcDialSeekBar.labelColor = Color.WHITE
        binding.mpStageInlineLyricPrimary.setTextColor(Color.WHITE)
        binding.mpStageInlineLyricSub.setTextColor(Color.parseColor("#CBD5E1"))
        binding.mpInlineLyricSnippet.setTextColor(Color.WHITE)
        binding.mpNextUpLabel.setTextColor(Color.parseColor("#CBD5E1"))
        binding.mpNextUpTitle.setTextColor(Color.WHITE)
        listOf(
            binding.mpRailStageBtn,
            binding.mpRailMoreBtn,
            binding.mpRailLikeBtn,
            binding.mpRailPrevBtn,
            binding.mpRailPlayBtn,
            binding.mpRailNextBtn
        ).forEachIndexed { rIdx, btn ->
            btn.background = MusicThemeManager.pillDrawable(
                if (rIdx == 4) Color.parseColor("#A6000000") else Color.parseColor("#78000000"),
                if (rIdx == 4) theme.accentColor else Color.parseColor("#44FFFFFF"),
                22f,
                dp
            )
            if (rIdx != 2) btn.imageTintList = ColorStateList.valueOf(Color.WHITE)
        }
    }

    private fun updateSegmentPillsUi() {
        val dp = resources.displayMetrics.density
        val activeBg = MusicThemeManager.ctaDrawable(theme, 13f, dp)
        val activeText = MusicThemeManager.ctaTextColor(theme)
        val inactiveText = theme.mutedTextColor
        val entries = listOf(
            StageMode.ARTWORK to binding.mpTabSong,
            StageMode.LYRICS to binding.mpTabLyrics,
            StageMode.QUEUE to binding.mpTabQueue
        )
        entries.forEach { (m, tv) ->
            val on = m == stageMode
            tv.background = if (on) activeBg.constantState?.newDrawable()?.mutate() ?: activeBg else null
            tv.setTextColor(if (on) activeText else inactiveText)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupArtGestures() {
        val detector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                val willPlay = !MusicPlayerController.state.value.isPlaying
                MusicHaptics.click(binding.mpArtStage)
                MusicPlayerController.togglePlayPause()
                showCenterPlayPausePulse(willPlay)
                return true
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                MusicHaptics.tick(binding.mpArtStage)
                val width = binding.mpArtStage.width.coerceAtLeast(1)
                val isForward = e.x > width / 2f
                seekRelative(if (isForward) 10_000L else -10_000L, isForward)
                return true
            }
        })
        val swipeSlop = android.view.ViewConfiguration.get(this).scaledTouchSlop
        var artDownX = 0f
        var artSwiping = false
        binding.mpArtStage.setOnTouchListener { v, ev ->
            detector.onTouchEvent(ev)
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    artDownX = ev.rawX
                    artSwiping = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.rawX - artDownX
                    if (kotlin.math.abs(dx) > swipeSlop) {
                        artSwiping = true
                        binding.mpArtCard.translationX = (dx * 0.45f).coerceIn(-160f, 160f)
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val dx = ev.rawX - artDownX
                    binding.mpArtCard.animate().translationX(0f).setDuration(190).start()
                    if (artSwiping) {
                        if (dx < -110f) {
                            MusicHaptics.confirm(v)
                            MusicPlayerController.skipNext()
                        } else if (dx > 110f) {
                            MusicHaptics.confirm(v)
                            MusicPlayerController.skipPrevious()
                        }
                        artSwiping = false
                    } else {
                        v.performClick()
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun seekRelative(deltaMs: Long, isForward: Boolean) {
        val st = MusicPlayerController.state.value
        val dur = st.durationMs.coerceAtLeast(0L)
        val target = (st.positionMs + deltaMs).coerceIn(0L, dur)
        MusicPlayerController.seekTo(target)

        val badge = if (isForward) binding.mpSeekBadgeRight else binding.mpSeekBadgeLeft
        badge.animate().cancel()
        badge.alpha = 1f
        badge.visibility = View.VISIBLE
        badge.animate().alpha(0f).setStartDelay(550L).setDuration(250L).withEndAction {
            badge.visibility = View.GONE
        }.start()
    }

    private fun showCenterPlayPausePulse(willPlay: Boolean) {
        videoHandler.removeCallbacks(hideCenterOverlayRunnable)
        binding.mpCenterPlayPauseIcon.setImageResource(
            if (willPlay) R.drawable.ic_play_arrow_solid else R.drawable.ic_pause
        )
        val ov = binding.mpCenterPlayPauseOverlay
        ov.animate().cancel()
        ov.visibility = View.VISIBLE
        ov.alpha = 0f
        ov.scaleX = 0.78f
        ov.scaleY = 0.78f
        ov.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(180L)
            .setInterpolator(DecelerateInterpolator())
            .start()
        videoHandler.postDelayed(hideCenterOverlayRunnable, 720L)
    }

    private fun setupClicks() {
        binding.mpBackBtn.setOnClickListener {
            MusicHaptics.tick(it)
            finish()
        }
        binding.mpPlayPauseBtn.setOnClickListener {
            MusicHaptics.click(it)
            it.animate().scaleX(0.92f).scaleY(0.92f).setDuration(80).withEndAction {
                it.animate().scaleX(1f).scaleY(1f).setDuration(120).start()
            }.start()
            val willPlay = !MusicPlayerController.state.value.isPlaying
            MusicPlayerController.togglePlayPause()
            if (videoBgEnabled && !isVideoMode && bgVideoFrameRendered && bgVideoPlayer != null) {
                showCenterPlayPausePulse(willPlay)
            }
        }
        binding.mpPrevBtn.setOnClickListener {
            MusicHaptics.click(it)
            animateTapBounce(it)
            MusicPlayerController.skipPrevious()
        }
        binding.mpNextBtn.setOnClickListener {
            MusicHaptics.click(it)
            animateTapBounce(it)
            MusicPlayerController.skipNext()
        }
        binding.mpShuffleBtn.setOnClickListener {
            MusicHaptics.tick(it)
            animateTapBounce(it)
            MusicPlayerController.toggleShuffle()
        }
        binding.mpRepeatBtn.setOnClickListener {
            MusicHaptics.tick(it)
            animateTapBounce(it)
            MusicPlayerController.cycleRepeatMode()
        }

        binding.mpSourcePill.setOnClickListener {
            MusicHaptics.tick(it)
            animateTapBounce(it)
            showQualityDialog()
        }
        binding.mpBottomQueueBtn.setOnClickListener {
            MusicHaptics.tick(it)
            animateTapBounce(it)
            showQueueDialog()
        }
        binding.mpBottomLyricsBtn.setOnClickListener {
            MusicHaptics.tick(it)
            animateTapBounce(it)
            setStageMode(if (stageMode == StageMode.LYRICS) StageMode.ARTWORK else StageMode.LYRICS)
        }
        binding.mpLyricsStylePill.setOnClickListener {
            MusicHaptics.tick(it)
            animateTapBounce(it)
            val styles = MusicThemeManager.lyricsStyles
            val cur = MusicThemeManager.getLyricsStyle(this)
            val next = styles[(styles.indexOfFirst { s -> s.first == cur }.coerceAtLeast(0) + 1) % styles.size]
            MusicThemeManager.setLyricsStyle(this, next.first)
            binding.mpLyricsStylePill.text = "${next.second} ▾"
            MusicPlayerController.state.value.currentTrack?.let { tr ->
                loadedLyricsTrackId = ""
                loadLyricsFor(tr)
            }
        }

        val speeds = listOf(0.75f, 1.0f, 1.25f, 1.5f)
        binding.mpSpeedChip.setOnClickListener {
            MusicHaptics.tick(it)
            animateTapBounce(it)
            val cur = MusicPlayerController.state.value.playbackSpeed
            val next = speeds[(speeds.indexOfFirst { kotlin.math.abs(it - cur) < 0.05f } + 1) % speeds.size]
            MusicPlayerController.setPlaybackSpeed(next)
        }

        binding.mpLikeBtn.setOnClickListener {
            MusicHaptics.confirm(it)
            MusicPlayerController.state.value.currentTrack?.let { tr ->
                val willBeLiked = !MusicPlayerController.state.value.likedIds.contains(tr.id)
                MusicSvgAnim.playHeartPulse(binding.mpLikeBtn, willBeLiked)
                MusicPlayerController.toggleLike(this, tr)
            }
        }

        binding.mpDownloadBtn.setOnClickListener {
            MusicHaptics.confirm(it)
            animateTapBounce(it)
            MusicSvgAnim.playDownloadArrow(binding.mpDownloadBtn)
            MusicPlayerController.state.value.currentTrack?.let { tr -> downloadTrack(tr) }
        }

        binding.mpTabSong.setOnClickListener {
            MusicHaptics.tick(it)
            setStageMode(StageMode.ARTWORK)
        }
        binding.mpTabLyrics.setOnClickListener {
            MusicHaptics.tick(it)
            setStageMode(StageMode.LYRICS)
        }
        binding.mpTabQueue.setOnClickListener {
            MusicHaptics.tick(it)
            showQueueDialog()
        }
        binding.mpMoreBtn.setOnClickListener {
            MusicHaptics.tick(it)
            animateTapBounce(it)
            showOptionsBottomSheet()
        }
        binding.mpVideoSwitchBtn.isVisible = true
        binding.mpVideoSwitchBtn.setOnClickListener {
            MusicHaptics.confirm(it)
            animateTapBounce(it)
            val st = MusicPlayerController.state.value
            val tr = st.currentTrack ?: return@setOnClickListener
            if (tr.localUri.isNotBlank()) return@setOnClickListener
            enterVideoMode(st.videoOptions)
        }
        binding.mpReelFlowBtn.background = MusicThemeManager.pillDrawable(
            ColorUtils.setAlphaComponent(theme.surfaceColor, 195),
            ColorUtils.setAlphaComponent(theme.accentColor, 175),
            12f,
            resources.displayMetrics.density
        )
        binding.mpReelFlowBtn.imageTintList = ColorStateList.valueOf(theme.primaryTextColor)
        binding.mpReelFlowBtn.setOnClickListener {
            MusicHaptics.confirm(it)
            animateTapBounce(it)
            val st = MusicPlayerController.state.value
            stopBgVideo()
            MusicFlowActivity.launch(this, st.queue, st.currentIndex)
        }
        binding.mpVideoBgToggleBtn.setOnClickListener {
            MusicHaptics.confirm(it)
            animateTapBounce(it)
            val turningOffVideo = videoBgEnabled
            videoBgEnabled = !videoBgEnabled
            MusicThemeManager.setVideoBgEnabled(this, videoBgEnabled)
            if (videoBgEnabled) {
                triedBgUrls.clear()
                MusicPlayerController.ensureVideoOptions(this)
            } else if (turningOffVideo && stageMode != StageMode.ARTWORK) {
                setStageMode(StageMode.ARTWORK)
                return@setOnClickListener
            }
            applyDynamicThemeBackground()
            val st = MusicPlayerController.state.value
            updateBgVideoState(st.currentTrack?.id.orEmpty(), st.videoOptions)
        }
        binding.mpBottomEqBtn.setOnClickListener {
            MusicHaptics.tick(it)
            MusicAudioFx.showSheet(this)
        }
        binding.mpBottomTimerBtn.setOnClickListener {
            MusicHaptics.tick(it)
            showSleepTimerDialog()
        }
        binding.mpCenterToolPill.setOnClickListener {
            MusicHaptics.tick(it)
            MusicAudioFx.showSheet(this)
        }
        binding.mpStyleSwitcherPill.setOnClickListener {
            MusicHaptics.confirm(it)
            animateTapBounce(it)
            openPlayerStyleStudio()
        }
        binding.mpPartyBtn.setOnClickListener {
            MusicHaptics.confirm(it)
            animateTapBounce(it)
            PartyDialogs.showPartySheet(this, this)
        }
        binding.mpLyricsCloseBtn.setOnClickListener {
            MusicHaptics.tick(it)
            setStageMode(StageMode.ARTWORK)
        }
        binding.mpLyricsDnaBtn.setOnClickListener {
            MusicHaptics.tick(it)
            MusicPlayerController.state.value.currentTrack?.let { tr ->
                DotWaveDialogs.showSongDnaDialog(this, tr)
            }
        }
        binding.mpLyricsCopyAllBtn.setOnClickListener {
            MusicHaptics.confirm(it)
            val fullText = when {
                currentLyrics.syncedLines.isNotEmpty() -> currentLyrics.syncedLines.joinToString("\n") { l -> l.text }
                currentLyrics.plainLyrics.isNotBlank() -> currentLyrics.plainLyrics
                else -> ""
            }
            if (fullText.isBlank()) {
                Toast.makeText(this, "Lyrics not loaded yet", Toast.LENGTH_SHORT).show()
            } else {
                val cm = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText("DotMelo Lyrics", fullText))
                Toast.makeText(this, "Full lyrics copied!", Toast.LENGTH_SHORT).show()
            }
        }
        binding.mpVoltInsightCard.setOnClickListener {
            MusicHaptics.tick(it)
            setStageMode(StageMode.LYRICS)
        }
        binding.mpSpectrumWaveform.onSeekFractionChanged = { frac, fromUserEnd ->
            userSeeking = !fromUserEnd
            val dur = MusicPlayerController.state.value.durationMs.coerceAtLeast(1L)
            val targetMs = (frac * dur).toLong()
            binding.mpElapsed.text = formatTimeMs(targetMs)
            binding.mpRemaining.text = "-${formatTimeMs((dur - targetMs).coerceAtLeast(0L))}"
            binding.mpSeekBar.progress = (frac * 1000f).toInt().coerceIn(0, 1000)
            if (fromUserEnd) {
                MusicPlayerController.seekTo(targetMs)
            }
        }
        binding.mpQueueShufflePill.setOnClickListener {
            MusicHaptics.tick(it)
            MusicPlayerController.toggleShuffle()
        }
        binding.mpQueueRepeatPill.setOnClickListener {
            MusicHaptics.tick(it)
            MusicPlayerController.cycleRepeatMode()
        }
        binding.mpQueueRadioPill.setOnClickListener {
            MusicHaptics.confirm(it)
            playRandomFromPlayer()
        }

        var metaDownX = 0f
        binding.mpMetaRow.setOnTouchListener { _, ev ->
            if (!MusicThemeManager.isSwipeToChangeSong(this)) return@setOnTouchListener false
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> { metaDownX = ev.rawX; false }
                MotionEvent.ACTION_UP -> {
                    val dx = ev.rawX - metaDownX
                    if (dx < -130f) { MusicHaptics.confirm(binding.mpMetaRow); MusicPlayerController.skipNext(); true }
                    else if (dx > 130f) { MusicHaptics.confirm(binding.mpMetaRow); MusicPlayerController.skipPrevious(); true }
                    else false
                }
                else -> false
            }
        }
        binding.mpArtist.setOnClickListener {
            val tr = MusicPlayerController.state.value.currentTrack ?: return@setOnClickListener
            MusicHaptics.tick(it)
            ArtistProfileActivity.launchByName(this, tr.artist, tr.imageUrl)
        }
        binding.mpQueueClearBtn.setOnClickListener {
            MusicHaptics.tick(it)
            MusicPlayerController.clearUpcomingQueue()
        }
        binding.mpLyricsJumpBtn.setOnClickListener {
            lyricsUserScrolled = false
            binding.mpLyricsJumpBtn.isVisible = false
            highlightLyricsLine(MusicPlayerController.state.value.positionMs)
        }
        binding.mpLyricsScroll.setOnTouchListener { _, ev ->
            if (ev.actionMasked == MotionEvent.ACTION_MOVE && currentLyrics.syncedLines.isNotEmpty()) {
                lyricsUserScrolled = true
                binding.mpLyricsJumpBtn.isVisible = true
            }
            false
        }

        setupVideoHudClicks()

        // Interactive Vinyl Turntable tap & Right Vertical Circular Control Stack
        binding.mpTurntableVinylView.setOnClickListener {
            MusicHaptics.confirm(it)
            animateTapBounce(it)
            MusicPlayerController.togglePlayPause()
        }
        binding.mpRailStageBtn.setOnClickListener {
            MusicHaptics.tick(it)
            animateTapBounce(it)
            setStageMode(if (stageMode == StageMode.LYRICS) StageMode.ARTWORK else StageMode.LYRICS)
        }
        binding.mpRailMoreBtn.setOnClickListener {
            MusicHaptics.tick(it)
            animateTapBounce(it)
            showOptionsBottomSheet()
        }
        binding.mpRailLikeBtn.setOnClickListener {
            MusicHaptics.confirm(it)
            MusicPlayerController.state.value.currentTrack?.let { tr ->
                val willBeLiked = !MusicPlayerController.state.value.likedIds.contains(tr.id)
                MusicSvgAnim.playHeartPulse(binding.mpRailLikeBtn, willBeLiked)
                MusicPlayerController.toggleLike(this, tr)
            }
        }
        binding.mpRailPrevBtn.setOnClickListener {
            MusicHaptics.click(it)
            animateTapBounce(it)
            MusicPlayerController.skipPrevious()
        }
        binding.mpRailPlayBtn.setOnClickListener {
            MusicHaptics.confirm(it)
            animateTapBounce(it)
            MusicPlayerController.togglePlayPause()
        }
        binding.mpRailNextBtn.setOnClickListener {
            MusicHaptics.click(it)
            animateTapBounce(it)
            MusicPlayerController.skipNext()
        }

        // M3 Expressive Giant 3-Pill Transport & Bottom Split Utility Row
        binding.mpM3PrevBtn.setOnClickListener {
            MusicHaptics.click(it)
            animateTapBounce(it)
            MusicPlayerController.skipPrevious()
        }
        binding.mpM3PlayBtn.setOnClickListener {
            MusicHaptics.confirm(it)
            animateTapBounce(it)
            MusicPlayerController.togglePlayPause()
        }
        binding.mpM3NextBtn.setOnClickListener {
            MusicHaptics.click(it)
            animateTapBounce(it)
            MusicPlayerController.skipNext()
        }
        binding.mpM3LyricsCircleBtn.setOnClickListener {
            MusicHaptics.tick(it)
            animateTapBounce(it)
            setStageMode(if (stageMode == StageMode.LYRICS) StageMode.ARTWORK else StageMode.LYRICS)
        }
        binding.mpM3ShuffleSeg.setOnClickListener {
            MusicHaptics.tick(it)
            animateTapBounce(it)
            MusicPlayerController.toggleShuffle()
        }
        binding.mpM3RepeatSeg.setOnClickListener {
            MusicHaptics.tick(it)
            animateTapBounce(it)
            MusicPlayerController.cycleRepeatMode()
        }
        binding.mpM3QueueCircleBtn.setOnClickListener {
            MusicHaptics.tick(it)
            animateTapBounce(it)
            showQueueDialog()
        }

        // Next-Up Bar & Inline Lyrics Stage Clicks
        binding.mpNextUpInfoWrap.setOnClickListener {
            MusicHaptics.tick(it)
            showQueueDialog()
        }
        binding.mpNextUpThumb.setOnClickListener {
            MusicHaptics.tick(it)
            showQueueDialog()
        }
        binding.mpNextUpQueueBtn.setOnClickListener {
            MusicHaptics.tick(it)
            animateTapBounce(it)
            showQueueDialog()
        }
        binding.mpNextUpLyricsBtn.setOnClickListener {
            MusicHaptics.tick(it)
            animateTapBounce(it)
            setStageMode(if (stageMode == StageMode.LYRICS) StageMode.ARTWORK else StageMode.LYRICS)
        }
        binding.mpNextUpAddBtn.setOnClickListener {
            MusicHaptics.confirm(it)
            animateTapBounce(it)
            val st = MusicPlayerController.state.value
            val target = st.currentTrack ?: st.queue.getOrNull(st.currentIndex + 1) ?: return@setOnClickListener
            showAddToPlaylistDialog(target)
        }
        binding.mpInlineLyricSnippet.setOnClickListener {
            MusicHaptics.tick(it)
            setStageMode(StageMode.LYRICS)
        }
        binding.mpStageInlineLyricPrimary.setOnClickListener {
            MusicHaptics.tick(it)
            setStageMode(StageMode.LYRICS)
        }

        binding.mpArcDialSeekBar.onSeekListener = { prog, fromUser, isFinished ->
            if (fromUser) {
                userSeeking = !isFinished
                val dur = MusicPlayerController.state.value.durationMs
                val target = (dur * prog) / 1000L
                binding.mpArcDialSeekBar.elapsedText = formatTimeMs(target)
                binding.mpArcDialSeekBar.durationText = formatTimeMs(dur)
                binding.mpElapsed.text = formatTimeMs(target)
                binding.mpRemaining.text = "-${formatTimeMs((dur - target).coerceAtLeast(0L))}"
                if (isFinished) {
                    MusicHaptics.tick(binding.mpArcDialSeekBar)
                    MusicPlayerController.seekTo(target)
                }
            }
        }
        binding.mpVolumeSeekBar.setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: android.widget.SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    val am = getSystemService(AUDIO_SERVICE) as? android.media.AudioManager ?: return
                    val maxVol = am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                    am.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, progress.coerceIn(0, maxVol), 0)
                }
            }
            override fun onStartTrackingTouch(seekBar: android.widget.SeekBar?) {
                MusicHaptics.tick(binding.mpVolumeSeekBar)
            }
            override fun onStopTrackingTouch(seekBar: android.widget.SeekBar?) {}
        })
        syncVolumeSliderFromSystem()

        binding.mpSeekBar.onSeekListener = { prog, fromUser, isFinished ->
            if (fromUser) {
                userSeeking = !isFinished
                val dur = MusicPlayerController.state.value.durationMs
                val target = (dur * prog) / 1000L
                binding.mpElapsed.text = formatTimeMs(target)
                binding.mpRemaining.text = "-${formatTimeMs((dur - target).coerceAtLeast(0L))}"
                if (isFinished) {
                    MusicHaptics.tick(binding.mpSeekBar)
                    MusicPlayerController.seekTo(target)
                }
            }
        }

        attachPlayerGlassPhysics()
    }

    private fun attachPlayerGlassPhysics() {
        val glassButtons = listOf(
            binding.mpPrevBtn,
            binding.mpNextBtn,
            binding.mpDownloadBtn,
            binding.mpLikeBtn,
            binding.mpMoreBtn,
            binding.mpBackBtn,
            binding.mpStyleSwitcherPill,
            binding.mpPartyBtn,
            binding.mpSpeedChip,
            binding.mpVideoSwitchBtn,
            binding.mpVideoBgToggleBtn,
            binding.mpReelFlowBtn,
            binding.mpRailStageBtn,
            binding.mpRailMoreBtn,
            binding.mpRailLikeBtn,
            binding.mpRailPrevBtn,
            binding.mpRailPlayBtn,
            binding.mpRailNextBtn
        )
        glassButtons.forEach { btn ->
            springAttachedIds.add(btn.id)
            LiquidSpring.attachGlassTouchPhysics(btn, pressScale = 0.94f)
        }
        springAttachedIds.add(binding.mpPlayPauseBtn.id)
        LiquidSpring.attachGlassTouchPhysics(
            binding.mpPlayPauseBtn,
            pressScale = 0.93f,
            drawableProvider = { binding.mpPlayPauseBg.background as? LiquidGlassDrawable }
        )
    }

    private fun syncM3SplitButtons(st: MusicPlaybackState, dp: Float) {
        val isVideoActive = videoBgEnabled && bgVideoFrameRendered
        val m3 = MusicThemeManager.m3Tokens(theme)
        val mutedInk = if (isVideoActive) Color.parseColor("#CBD5E1") else theme.mutedTextColor
        val inactiveFill = if (isVideoActive) Color.parseColor("#661A202C") else m3.surfaceContainerHigh
        val activeFill = theme.accentColor
        val activeInk = MusicThemeManager.ctaTextColor(theme)

        val rOuter = 21f * dp
        val rInner = 4f * dp
        binding.mpM3ShuffleSeg.background = GradientDrawable().apply {
            setColor(if (st.shuffleEnabled) activeFill else inactiveFill)
            cornerRadii = floatArrayOf(rOuter, rOuter, rInner, rInner, rInner, rInner, rOuter, rOuter)
        }
        binding.mpM3ShuffleSeg.imageTintList = ColorStateList.valueOf(
            if (st.shuffleEnabled) activeInk else mutedInk
        )

        val repOn = st.repeatMode != MusicRepeatMode.OFF
        val repFill = if (st.repeatMode == MusicRepeatMode.ONE) theme.accentColor else activeFill
        binding.mpM3RepeatSeg.background = GradientDrawable().apply {
            setColor(if (repOn) repFill else inactiveFill)
            cornerRadii = floatArrayOf(rInner, rInner, rOuter, rOuter, rOuter, rOuter, rInner, rInner)
        }
        binding.mpM3RepeatSeg.imageTintList = ColorStateList.valueOf(
            if (repOn) activeInk else mutedInk
        )
    }

    private fun lyricsStyleLabel(id: String): String =
        MusicThemeManager.lyricsStyles.firstOrNull { it.first == id }?.second ?: "Apple Float"

    private fun layoutStyleLabel(id: String): String =
        MusicThemeManager.nowPlayingStyles.firstOrNull { it.first == id }?.second ?: "Apple Music"

    private fun seekStyleLabel(id: String): String = when (id) {
        "m3_pill" -> "M3 Pill"
        "apple_bar" -> "Apple Bar"
        "nothing_dots" -> "Nothing Dots"
        else -> "M3 Wavy"
    }

    private fun playRandomFromPlayer() {
        val q = MusicPlayerController.state.value.queue
        if (q.size > 1) {
            val curIdx = MusicPlayerController.state.value.currentIndex
            var next = q.indices.random()
            if (next == curIdx) next = (curIdx + 1) % q.size
            MusicPlayerController.playQueue(this, q, next)
            return
        }
        lifecycleScope.launch {
            val res = MusicRepository.searchTracks(
                listOf("Trending Hindi Songs", "Punjabi Party Mix", "Arijit Singh Hits", "Top Pop 2026").random()
            ).shuffled()
            if (!isDestroyed && res.isNotEmpty()) {
                MusicPlayerController.playQueue(this@MusicPlayerActivity, res, 0)
            }
        }
    }

    private fun setStageMode(mode: StageMode) {
        val prevMode = stageMode
        stageMode = mode
        val dp = resources.displayMetrics.density
        binding.mpArtStage.isVisible = mode == StageMode.ARTWORK
        binding.mpLyricsFrame.isVisible = mode == StageMode.LYRICS
        binding.mpQueueContainer.isVisible = mode == StageMode.QUEUE
        applyPlayerStyleGeometry()
        applyDynamicThemeBackground()
        updateSegmentPillsUi()
        val st = MusicPlayerController.state.value
        updateBgVideoState(st.currentTrack?.id.orEmpty(), st.videoOptions)

        if (prevMode != mode && !MusicThemeManager.isReducedMotion(this)) {
            val activeStage: View = when (mode) {
                StageMode.LYRICS -> binding.mpLyricsFrame
                StageMode.QUEUE -> binding.mpQueueContainer
                else -> binding.mpArtStage
            }
            activeStage.alpha = 0f
            activeStage.translationY = 16f * dp
            activeStage.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(240L)
                .setInterpolator(DecelerateInterpolator())
                .start()
        }

        if (mode == StageMode.LYRICS) {
            lyricsUserScrolled = false
            binding.mpLyricsJumpBtn.isVisible = false
            MusicPlayerController.state.value.currentTrack?.let { loadLyricsFor(it) }
        } else if (mode == StageMode.QUEUE) {
            val curIdx = MusicPlayerController.state.value.currentIndex
            if (curIdx >= 0) {
                binding.mpQueueRecycler.post {
                    binding.mpQueueRecycler.scrollToPosition(curIdx)
                }
            }
        }
    }

    private fun updateVinylRotation(playing: Boolean) {
        val motionReduced = MusicThemeManager.isReducedMotion(this)
        if (motionReduced) {
            playBtnSpinAnimator?.cancel()
            binding.mpPlayPauseBg.rotation = 0f
        } else {
            if (playBtnSpinAnimator == null) {
                playBtnSpinAnimator = ObjectAnimator.ofFloat(binding.mpPlayPauseBg, View.ROTATION, 0f, 360f).apply {
                    duration = 14000L
                    repeatCount = ObjectAnimator.INFINITE
                    interpolator = LinearInterpolator()
                }
            }
            playBtnSpinAnimator?.let { pAnim ->
                if (playing) {
                    if (!pAnim.isStarted) pAnim.start() else if (pAnim.isPaused) pAnim.resume()
                } else {
                    if (pAnim.isRunning) pAnim.pause()
                }
            }
        }

        vinylAnimator?.cancel()
        binding.mpArtCard.rotation = 0f

        if (playing && !motionReduced && MusicThemeManager.isRotatingArt(this)) {
            if (glowAnimator == null) {
                glowAnimator = AnimatorSet().apply {
                    val sx = ObjectAnimator.ofFloat(binding.mpArtGlow, View.SCALE_X, 0.94f, 1.09f).apply {
                        repeatMode = ObjectAnimator.REVERSE; repeatCount = ObjectAnimator.INFINITE; duration = 2600L
                    }
                    val sy = ObjectAnimator.ofFloat(binding.mpArtGlow, View.SCALE_Y, 0.94f, 1.09f).apply {
                        repeatMode = ObjectAnimator.REVERSE; repeatCount = ObjectAnimator.INFINITE; duration = 2600L
                    }
                    val al = ObjectAnimator.ofFloat(binding.mpArtGlow, View.ALPHA, 0.45f, 0.95f).apply {
                        repeatMode = ObjectAnimator.REVERSE; repeatCount = ObjectAnimator.INFINITE; duration = 2600L
                    }
                    playTogether(sx, sy, al)
                }
            }
            glowAnimator?.let { if (!it.isStarted) it.start() else if (it.isPaused) it.resume() }
            float3dAnimator?.cancel()
            float3dAnimator = null
            binding.mpArtCard.translationY = 0f
        } else {
            glowAnimator?.pause()
            float3dAnimator?.pause()
            binding.mpArtCard.translationY = 0f
        }
    }

    private fun observePlayback() {
        lifecycleScope.launch {
            PartyRoomManager.roomState.collectLatest { partySt ->
                val dp = resources.displayMetrics.density
                val isDarkOverlay = videoBgEnabled && bgVideoFrameRendered
                binding.mpPartyBtn.text = if (partySt.active) {
                    if (partySt.isHost && partySt.pendingRequests.isNotEmpty()) {
                        "● #${partySt.roomCode} (${partySt.pendingRequests.size})"
                    } else {
                        "● #${partySt.roomCode}"
                    }
                } else {
                    "✦ Party"
                }
                binding.mpPartyBtn.background = when {
                    partySt.active -> MusicThemeManager.ctaDrawable(theme, 17f, dp)
                    isDarkOverlay -> MusicThemeManager.pillDrawable(Color.parseColor("#88000000"), Color.parseColor("#3DFFFFFF"), 17f, dp)
                    else -> MusicThemeManager.pillDrawable(
                        ColorUtils.setAlphaComponent(theme.surfaceColor, if (theme.isLight) 235 else 185),
                        theme.strokeColor,
                        17f,
                        dp
                    )
                }
                binding.mpPartyBtn.setTextColor(
                    when {
                        partySt.active -> MusicThemeManager.ctaTextColor(theme)
                        isDarkOverlay -> Color.WHITE
                        else -> theme.primaryTextColor
                    }
                )
            }
        }
        lifecycleScope.launch {
            MusicPlayerController.state.collectLatest { st ->
                val tr = st.currentTrack
                if (tr == null) {
                    finish()
                    return@collectLatest
                }

                val trackChanged = tr.id != lastUiTrackId
                val playChanged = st.isPlaying != lastUiPlaying
                val bufChanged = st.isBuffering != lastUiBuffering
                val videoChanged = st.videoOptions.size != lastUiVideoCount || st.isVideoSearching != lastUiVideoSearching
                val queueSig = "${st.queue.size}:${st.currentIndex}:${st.shuffleEnabled}:${st.repeatMode}:${st.likedIds.size}"
                val queueChanged = queueSig != lastUiQueueSig || trackChanged || playChanged

                val speedChanged = kotlin.math.abs(st.playbackSpeed - lastUiSpeed) > 0.01f
                if (speedChanged || trackChanged) {
                    val speedStr = if (kotlin.math.abs(st.playbackSpeed - st.playbackSpeed.toInt()) < 0.01f) {
                        "${st.playbackSpeed.toInt()}.0x"
                    } else {
                        String.format(java.util.Locale.US, "%.2f", st.playbackSpeed).trimEnd('0').trimEnd('.') + "x"
                    }
                    binding.mpSpeedChip.text = speedStr
                    if (speedChanged && !trackChanged && !MusicThemeManager.isReducedMotion(this@MusicPlayerActivity)) {
                        binding.mpSpeedChip.animate().scaleX(1.16f).scaleY(1.16f).setDuration(110L).withEndAction {
                            binding.mpSpeedChip.animate().scaleX(1f).scaleY(1f).setDuration(150L).start()
                        }.start()
                    }
                }

                if (trackChanged || bufChanged || playChanged || st.errorMessage != null) {
                    binding.mpTitle.text = tr.title
                    binding.mpArtist.text = tr.artist
                    binding.mpPlayingFrom.isVisible = false
                    val qualLabel = when (st.selectedQuality) {
                        "320" -> "320 KBPS HD"
                        "160" -> "160 KBPS HQ"
                        "96" -> "96 KBPS SAVER"
                        else -> "HD AUDIO"
                    }
                    binding.mpSourcePill.isVisible = MusicThemeManager.isShowCodecBadge(this@MusicPlayerActivity)
                    binding.mpSourcePill.text = "$qualLabel ▾"
                    binding.mpSpeedChip.text = "${st.playbackSpeed}x"
                    binding.mpDownloadBtn.isVisible = tr.localUri.isBlank()
                    if (trackChanged) {
                        preloadLyricsFor(tr)
                    }
                }

                if (trackChanged || videoChanged || bufChanged || playChanged) {
                    binding.mpVideoSwitchBtn.isVisible = tr.localUri.isBlank()
                    binding.mpVideoSwitchText.text = if (st.videoOptions.isNotEmpty()) "Full Video" else if (st.isVideoSearching) "Video..." else "Full Video"
                    binding.mpVideoBgToggleBtn.isVisible = tr.localUri.isBlank()
                    if (pendingStartInVideo && st.videoOptions.isNotEmpty()) {
                        pendingStartInVideo = false
                        enterVideoMode(st.videoOptions)
                    }
                    updateBgVideoState(tr.id, st.videoOptions)
                }

                if (playChanged || trackChanged) {
                    MusicSvgAnim.setPlayPauseIcon(binding.mpPlayPauseIcon, st.isPlaying, animateTransition = !trackChanged)
                    MusicSvgAnim.setPlayPauseIcon(binding.mpM3PlayIcon, st.isPlaying, animateTransition = !trackChanged)
                    MusicSvgAnim.setPlayPauseIcon(binding.mpRailPlayBtn, st.isPlaying, animateTransition = !trackChanged)
                    binding.mpSeekBar.isPlayingActive = st.isPlaying
                    binding.mpTurntableVinylView.isPlayingActive = st.isPlaying
                    updateVinylRotation(st.isPlaying)
                    binding.mpSpectrumWaveform.setPlaying(st.isPlaying)
                    binding.mpNothingDotMatrix.isPlayingActive = st.isPlaying
                    if (lastArtPlayingScale != st.isPlaying) {
                        lastArtPlayingScale = st.isPlaying
                        val s = if (st.isPlaying) 1.0f else 0.94f
                        binding.mpArtCard.animate().scaleX(s).scaleY(s).setDuration(260).start()
                    }
                }
                val wantedSeek = MusicThemeManager.getSeekBarStyle(this@MusicPlayerActivity)
                if (wantedSeek != lastUiSeekStyle) {
                    lastUiSeekStyle = wantedSeek
                    binding.mpSeekBar.seekStyle = wantedSeek
                }

                if (queueChanged) {
                    lastUiQueueSig = queueSig
                    val totalQSec = st.queue.sumOf { it.durationSec.coerceAtLeast(0) }
                    val totalDurText = if (totalQSec >= 3600) {
                        String.format("%d:%02d:%02d", totalQSec / 3600, (totalQSec % 3600) / 60, totalQSec % 60)
                    } else {
                        String.format("%d:%02d", totalQSec / 60, totalQSec % 60)
                    }
                    binding.mpQueueHeader.text = "Continue Playing • ${st.queue.size} songs ($totalDurText)"
                    val dp = resources.displayMetrics.density
                    val queueCtaText = MusicThemeManager.ctaTextColor(theme)
                    binding.mpQueueShufflePill.background = if (st.shuffleEnabled) MusicThemeManager.ctaDrawable(theme, 16f, dp)
                    else MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 16f, dp)
                    binding.mpQueueShufflePill.setTextColor(if (st.shuffleEnabled) queueCtaText else theme.primaryTextColor)
                    val repOn = st.repeatMode != MusicRepeatMode.OFF
                    binding.mpQueueRepeatPill.background = if (repOn) MusicThemeManager.ctaDrawable(theme, 16f, dp)
                    else MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 16f, dp)
                    binding.mpQueueRepeatPill.setTextColor(if (repOn) queueCtaText else theme.primaryTextColor)
                    binding.mpQueueRepeatPill.text = if (st.repeatMode == MusicRepeatMode.ONE) "Repeat One" else "Repeat"

                    queueAdapter.update(st.queue)
                    queueAdapter.updatePlaybackMeta(tr.id, st.isPlaying, st.likedIds)
                    if (!isDraggingQueueSheet) {
                        queueSheetAdapter?.let { qa ->
                            qa.update(st.queue)
                            qa.updatePlaybackMeta(tr.id, st.isPlaying, st.likedIds)
                        }
                    }
                    queueSheetHeaderTv?.text = if (st.queue.size <= 1) {
                        "Up Next • Loading mix..."
                    } else {
                        "Up Next • ${st.queue.size} songs ($totalDurText)"
                    }
                    queueSheetShufflePill?.let { sp ->
                        sp.background = if (st.shuffleEnabled) MusicThemeManager.ctaDrawable(theme, 14f, dp)
                        else MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 14f, dp)
                        sp.setTextColor(if (st.shuffleEnabled) MusicThemeManager.ctaTextColor(theme) else theme.primaryTextColor)
                    }
                    queueSheetRepeatPill?.let { rp ->
                        rp.background = if (repOn) MusicThemeManager.ctaDrawable(theme, 14f, dp)
                        else MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 14f, dp)
                        rp.setTextColor(if (repOn) MusicThemeManager.ctaTextColor(theme) else theme.primaryTextColor)
                        rp.text = if (st.repeatMode == MusicRepeatMode.ONE) "Repeat 1" else "Repeat"
                    }

                    val effectiveInk = if (videoBgEnabled && bgVideoFrameRendered) Color.WHITE else theme.primaryTextColor
                    val isLiked = st.likedIds.contains(tr.id)
                    val likedHeartTint = if (theme.isNothingMono) Color.parseColor("#D71921") else Color.parseColor("#EC4899")
                    binding.mpLikeBtn.setImageResource(if (isLiked) R.drawable.ic_heart else R.drawable.ic_heart_outline)
                    binding.mpLikeBtn.imageTintList = ColorStateList.valueOf(
                        if (isLiked) likedHeartTint else effectiveInk
                    )
                    binding.mpRailLikeBtn.setImageResource(if (isLiked) R.drawable.ic_heart else R.drawable.ic_heart_outline)
                    binding.mpRailLikeBtn.imageTintList = ColorStateList.valueOf(
                        if (isLiked) likedHeartTint else effectiveInk
                    )
                    binding.mpDownloadBtn.imageTintList = ColorStateList.valueOf(effectiveInk)
                    binding.mpShuffleBtn.imageTintList = ColorStateList.valueOf(
                        if (st.shuffleEnabled) theme.accentColor else theme.mutedTextColor
                    )
                    binding.mpRepeatBtn.imageTintList = ColorStateList.valueOf(
                        if (st.repeatMode == MusicRepeatMode.OFF) theme.mutedTextColor else theme.accentColor
                    )
                    binding.mpRepeatOneDot.isVisible = st.repeatMode == MusicRepeatMode.ONE
                    syncM3SplitButtons(st, dp)

                    val nextTrack = st.queue.getOrNull(st.currentIndex + 1)
                    if (nextTrack != null) {
                        binding.mpNextUpLabel.text = if (nextTrack.album.isNotBlank()) "Next from: ${nextTrack.album}" else "Up Next in Queue"
                        binding.mpNextUpTitle.text = "${nextTrack.title} • ${nextTrack.artist}"
                        if (nextTrack.imageUrl.isNotBlank()) {
                            binding.mpNextUpThumb.loadHdArtwork(nextTrack.imageUrl, R.drawable.ic_music, theme.accentColor)
                        } else {
                            binding.mpNextUpThumb.setImageResource(R.drawable.ic_music)
                            binding.mpNextUpThumb.imageTintList = ColorStateList.valueOf(theme.accentColor)
                        }
                    } else {
                        binding.mpNextUpLabel.text = "Up Next"
                        binding.mpNextUpTitle.text = "Auto-Radio Mix"
                        binding.mpNextUpThumb.setImageResource(R.drawable.ic_music)
                        binding.mpNextUpThumb.imageTintList = ColorStateList.valueOf(theme.accentColor)
                    }
                }

                lastUiTrackId = tr.id
                lastUiPlaying = st.isPlaying
                lastUiBuffering = st.isBuffering
                lastUiVideoCount = st.videoOptions.size
                lastUiVideoSearching = st.isVideoSearching
                lastUiSpeed = st.playbackSpeed

                if (tr.imageUrl != loadedArtUrl) {
                    loadedArtUrl = tr.imageUrl
                    binding.mpSpectrumWaveform.seedFromTrackKey(tr.id + tr.title)
                    binding.mpNothingDotMatrix.seedFromTrackKey(tr.id + tr.title)
                    if (!MusicThemeManager.isReducedMotion(this@MusicPlayerActivity)) {
                        binding.mpArtCard.alpha = 0.45f
                        binding.mpArtCard.scaleX = 0.90f
                        binding.mpArtCard.scaleY = 0.90f
                        binding.mpArtCard.animate()
                            .alpha(1f).scaleX(1f).scaleY(1f)
                            .setDuration(320L)
                            .setInterpolator(OvershootInterpolator(1.1f))
                            .start()
                    }
                    if (tr.imageUrl.isNotBlank()) {
                        isWideArtwork = false
                        applySmartArtworkFraming()
                        binding.mpArtwork.loadHdArtwork(tr.imageUrl, R.drawable.ic_music, theme.accentColor)
                        binding.mpArtBackdrop.loadHdArtwork(tr.imageUrl, R.drawable.ic_music, theme.accentColor)
                        binding.mpVinylCenterArt.loadHdArtwork(tr.imageUrl, R.drawable.ic_music, theme.accentColor)
                        binding.mpFullBleedArt.loadHdArtwork(tr.imageUrl, R.drawable.ic_music, theme.accentColor)
                        binding.mpEdgeBleedBackdrop.loadHdArtwork(tr.imageUrl, R.drawable.ic_music, theme.accentColor)
                        binding.mpEdgeBleedArt.loadHdArtwork(tr.imageUrl, R.drawable.ic_music, theme.accentColor)
                        extractArtworkGlow(tr.imageUrl)
                    } else {
                        isWideArtwork = false
                        applySmartArtworkFraming()
                        dynamicAccentTop = null
                        dynamicAccentMid = null
                        binding.mpTurntableVinylView.setArtworkBitmap(null)
                        applyDynamicThemeBackground()
                        binding.mpArtwork.setImageResource(R.drawable.ic_music)
                        binding.mpArtwork.imageTintList = ColorStateList.valueOf(theme.accentColor)
                        binding.mpArtBackdrop.setImageResource(R.drawable.ic_music)
                        binding.mpVinylCenterArt.setImageResource(R.drawable.ic_music)
                        binding.mpFullBleedArt.setImageResource(R.drawable.ic_music)
                        binding.mpEdgeBleedBackdrop.setImageResource(R.drawable.ic_music)
                        binding.mpEdgeBleedArt.setImageResource(R.drawable.ic_music)
                    }
                }
                if (playChanged && bgVideoPlayer != null && binding.mpBgVideoWrap.isVisible) {
                    bgVideoPlayer?.playWhenReady = st.isPlaying
                }
                if (trackChanged) {
                    binding.mpVoltInsightText.text = if (tr.album.isNotBlank()) {
                        "${tr.album} • Tap for Synced Lyrics"
                    } else {
                        "${tr.artist} • Live Synced Lyrics"
                    }
                }

                val remMs = MusicPlayerController.sleepTimerRemainingMs()
                val sleepRemMin = if (remMs > 0L) (remMs / 60_000L + 1).toInt() else 0
                val effectiveMoreInk = if (videoBgEnabled && bgVideoFrameRendered) Color.WHITE else theme.primaryTextColor
                binding.mpMoreBtn.imageTintList = ColorStateList.valueOf(
                    if (sleepRemMin > 0) theme.accentColor else effectiveMoreInk
                )
                val statusMsg = when {
                    st.errorMessage != null -> st.errorMessage
                    st.isBuffering -> "Loading stream..."
                    remMs > 0L -> {
                        val sec = (remMs / 1000L).toInt()
                        String.format("⏱ %02d:%02d • Sleep Timer", sec / 60, sec % 60)
                    }
                    else -> ""
                }
                if (binding.mpStatusMid.text.toString() != statusMsg) {
                    binding.mpStatusMid.isVisible = statusMsg.isNotEmpty()
                    binding.mpStatusMid.text = statusMsg
                }

                val dur = st.durationMs.coerceAtLeast(1L)
                if (!userSeeking) {
                    val frac = (st.positionMs.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
                    val progInt = (frac * 1000f).toInt().coerceIn(0, 1000)
                    binding.mpSeekBar.progress = progInt
                    binding.mpSeekBar.bufferedProgress = ((st.bufferedPositionMs * 1000L) / dur).toInt().coerceIn(0, 1000)
                    binding.mpArcDialSeekBar.progress = progInt
                    binding.mpArcDialSeekBar.elapsedText = formatTimeMs(st.positionMs)
                    binding.mpArcDialSeekBar.durationText = formatTimeMs(st.durationMs)
                    binding.mpTurntableVinylView.progressFraction = frac
                    binding.mpSpectrumWaveform.setProgressFraction(frac)
                    binding.mpElapsed.text = formatTimeMs(st.positionMs)
                    binding.mpRemaining.text = "-${formatTimeMs((st.durationMs - st.positionMs).coerceAtLeast(0L))}"
                }
                updateInlineStageLyrics(st.positionMs, tr)

                if (stageMode == StageMode.LYRICS) {
                    if (loadedLyricsTrackId != tr.id) {
                        loadLyricsFor(tr)
                    } else {
                        highlightLyricsLine(st.positionMs)
                    }
                }
            }
        }
    }

    private fun showQueueDialog() {
        val st = MusicPlayerController.state.value
        val dp = resources.displayMetrics.density
        val dialog = BottomSheetDialog(this)
        val screenH = resources.displayMetrics.heightPixels

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val r = 26f * dp
            background = GradientDrawable().apply {
                setColor(theme.bgBottomColor)
                cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
                setStroke((1f * dp).toInt().coerceAtLeast(1), theme.strokeColor)
            }
            setPadding((18 * dp).toInt(), (12 * dp).toInt(), (18 * dp).toInt(), (20 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (screenH * 0.86f).toInt()
            )
        }

        // Top drag handle
        root.addView(View(this).apply {
            background = MusicThemeManager.pillDrawable(
                ColorUtils.setAlphaComponent(theme.primaryTextColor, 72), Color.TRANSPARENT, 3f, dp
            )
            layoutParams = LinearLayout.LayoutParams((42 * dp).toInt(), (4 * dp).toInt()).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = (14 * dp).toInt()
            }
        })

        // Title + Close row
        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (12 * dp).toInt() }
        }
        val totalQSec = st.queue.sumOf { it.durationSec.coerceAtLeast(0) }
        val totalDurText = if (totalQSec >= 3600) {
            String.format("%d:%02d:%02d", totalQSec / 3600, (totalQSec % 3600) / 60, totalQSec % 60)
        } else {
            String.format("%d:%02d", totalQSec / 60, totalQSec % 60)
        }
        val headerTv = TextView(this).apply {
            text = "Up Next • ${st.queue.size} songs ($totalDurText)"
            setTextColor(theme.primaryTextColor)
            textSize = 18f
            setTypeface(null, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        queueSheetHeaderTv = headerTv
        val closeBtn = TextView(this).apply {
            text = "Done"
            textSize = 12.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(theme.accentColor)
            setPadding((14 * dp).toInt(), (7 * dp).toInt(), (14 * dp).toInt(), (7 * dp).toInt())
            background = MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 16f, dp)
            setOnClickListener { dialog.dismiss() }
        }
        headerRow.addView(headerTv)
        headerRow.addView(closeBtn)
        root.addView(headerRow)

        // Compact action bar inside dialog (Shuffle | Repeat | Radio | Clear Next)
        val actionsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (38 * dp).toInt()
            ).apply { bottomMargin = (12 * dp).toInt() }
        }
        fun makeActionPill(label: String, active: Boolean, marginEndDp: Int = 6, onTap: () -> Unit): TextView {
            return TextView(this).apply {
                text = label
                textSize = 11.5f
                gravity = Gravity.CENTER
                setTypeface(null, Typeface.BOLD)
                background = if (active) MusicThemeManager.ctaDrawable(theme, 14f, dp)
                else MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 14f, dp)
                setTextColor(if (active) MusicThemeManager.ctaTextColor(theme) else theme.primaryTextColor)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                    if (marginEndDp > 0) marginEnd = (marginEndDp * dp).toInt()
                }
                setOnClickListener {
                    MusicHaptics.tick(it)
                    onTap()
                }
            }
        }
        val shufPill = makeActionPill("Shuffle", st.shuffleEnabled) {
            MusicPlayerController.toggleShuffle()
        }
        val repOn = st.repeatMode != MusicRepeatMode.OFF
        val repPill = makeActionPill(if (st.repeatMode == MusicRepeatMode.ONE) "Repeat 1" else "Repeat", repOn) {
            MusicPlayerController.cycleRepeatMode()
        }
        val radioPill = makeActionPill("Radio Mix", false) {
            playRandomFromPlayer()
        }
        val clearPill = makeActionPill("Clear", false, marginEndDp = 0) {
            MusicPlayerController.clearUpcomingQueue()
        }
        queueSheetShufflePill = shufPill
        queueSheetRepeatPill = repPill
        actionsRow.addView(shufPill)
        actionsRow.addView(repPill)
        actionsRow.addView(radioPill)
        actionsRow.addView(clearPill)
        root.addView(actionsRow)

        val adapter = MusicTrackAdapter(
            items = st.queue,
            onPlayClick = { _, pos ->
                val q = MusicPlayerController.state.value.queue
                if (pos in q.indices) {
                    MusicPlayerController.playQueue(this, q, pos)
                }
            },
            onLikeClick = { tr -> MusicPlayerController.toggleLike(this, tr) },
            onDownloadClick = { tr -> downloadTrack(tr) },
            onMoreClick = { tr -> showTrackQueueMenu(tr) },
            isQueueMode = true,
            onRemoveAt = { pos ->
                MusicHaptics.tick(rvFallbackView())
                MusicPlayerController.removeFromQueue(pos)
            }
        )
        st.currentTrack?.let { adapter.updatePlaybackMeta(it.id, st.isPlaying, st.likedIds) }
        queueSheetAdapter = adapter

        val rv = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@MusicPlayerActivity)
            this.adapter = adapter
            itemAnimator = null
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }
        ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(
            ItemTouchHelper.UP or ItemTouchHelper.DOWN,
            ItemTouchHelper.LEFT or ItemTouchHelper.RIGHT
        ) {
            override fun onSelectedChanged(vh: RecyclerView.ViewHolder?, actionState: Int) {
                super.onSelectedChanged(vh, actionState)
                isDraggingQueueSheet = actionState == ItemTouchHelper.ACTION_STATE_DRAG
            }

            override fun clearView(recyclerView: RecyclerView, vh: RecyclerView.ViewHolder) {
                super.clearView(recyclerView, vh)
                isDraggingQueueSheet = false
            }

            override fun onMove(
                recyclerView: RecyclerView,
                vh: RecyclerView.ViewHolder,
                target: RecyclerView.ViewHolder
            ): Boolean {
                val from = vh.bindingAdapterPosition
                val to = target.bindingAdapterPosition
                if (from >= 0 && to >= 0 && from != to) {
                    adapter.moveLocal(from, to)
                    MusicPlayerController.moveQueueItem(from, to)
                    return true
                }
                return false
            }

            override fun onSwiped(vh: RecyclerView.ViewHolder, direction: Int) {
                val pos = vh.bindingAdapterPosition
                if (pos == MusicPlayerController.state.value.currentIndex) {
                    adapter.notifyItemChanged(pos)
                } else if (pos >= 0) {
                    MusicPlayerController.removeFromQueue(pos)
                }
            }
        }).attachToRecyclerView(rv)
        root.addView(rv)

        dialog.setOnDismissListener {
            isDraggingQueueSheet = false
            queueSheetAdapter = null
            queueSheetHeaderTv = null
            queueSheetShufflePill = null
            queueSheetRepeatPill = null
        }
        dialog.setContentView(root)
        dialog.setOnShowListener {
            val sheet = dialog.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
            sheet?.setBackgroundColor(Color.TRANSPARENT)
            sheet?.let {
                val beh = com.google.android.material.bottomsheet.BottomSheetBehavior.from(it)
                beh.state = com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
                beh.skipCollapsed = true
                beh.peekHeight = (screenH * 0.86f).toInt()
            }
            if (st.currentIndex >= 0) {
                rv.scrollToPosition(st.currentIndex)
            }
        }
        dialog.show()
    }

    private fun showQualityDialog() {
        val tr = MusicPlayerController.state.value.currentTrack ?: return
        val curQ = MusicThemeManager.getAudioQuality(this)
        val dp = resources.displayMetrics.density
        val dialog = BottomSheetDialog(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val r = 24f * dp
            background = GradientDrawable().apply {
                setColor(MusicThemeManager.modalColor(theme))
                cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
                setStroke((1f * dp).toInt().coerceAtLeast(1), theme.strokeColor)
            }
            setPadding((20 * dp).toInt(), (18 * dp).toInt(), (20 * dp).toInt(), (24 * dp).toInt())
        }
        root.addView(TextView(this).apply {
            text = "Audio Stream Quality"
            setTextColor(theme.primaryTextColor)
            textSize = 18f
            setTypeface(null, Typeface.BOLD)
            setPadding(0, 0, 0, (12 * dp).toInt())
        })
        tr.availableQualities().forEach { (qKey, label) ->
            val selected = curQ == qKey
            root.addView(TextView(this).apply {
                text = if (selected) "$label ✓" else label
                setTextColor(if (selected) Color.WHITE else theme.primaryTextColor)
                textSize = 14.5f
                setTypeface(null, Typeface.BOLD)
                background = if (selected) {
                    MusicThemeManager.ctaDrawable(theme, 14f, dp)
                } else {
                    MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 14f, dp)
                }
                setPadding((16 * dp).toInt(), (13 * dp).toInt(), (16 * dp).toInt(), (13 * dp).toInt())
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (8 * dp).toInt() }
                setOnClickListener {
                    if (qKey != "local") {
                        MusicPlayerController.setAudioQuality(this@MusicPlayerActivity, qKey)
                    }
                    dialog.dismiss()
                }
            })
        }
        dialog.setContentView(root)
        dialog.setOnShowListener {
            dialog.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
                ?.setBackgroundColor(Color.TRANSPARENT)
        }
        dialog.show()
    }

    private fun showOptionsBottomSheet() {
        val tr = MusicPlayerController.state.value.currentTrack ?: return
        val stNow = MusicPlayerController.state.value
        val dp = resources.displayMetrics.density
        val dialog = BottomSheetDialog(this)
        val redTrans = MusicThemeManager.isReducedTransparency(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val r = 28f * dp
            background = if (theme.isGlass) {
                LiquidGlassDrawable(theme, 28f, dp, highlighted = false, variant = GlassVariant.SHEET, reducedTransparency = redTrans)
            } else {
                GradientDrawable().apply {
                    setColor(MusicThemeManager.modalColor(theme))
                    cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
                    setStroke((1f * dp).toInt().coerceAtLeast(1), theme.strokeColor)
                }
            }
            setPadding((18 * dp).toInt(), (10 * dp).toInt(), (18 * dp).toInt(), (22 * dp).toInt())
        }

        // Handle bar
        root.addView(View(this).apply {
            background = MusicThemeManager.pillDrawable(
                ColorUtils.setAlphaComponent(theme.primaryTextColor, 72), Color.TRANSPARENT, 3f, dp
            )
            layoutParams = LinearLayout.LayoutParams((40 * dp).toInt(), (4 * dp).toInt()).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = (14 * dp).toInt()
            }
        })

        // Sleek Track Hero Summary Card
        val heroRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = when {
                theme.isNothingMono -> DotGridCardDrawable(theme.elevatedColor, theme.strokeColor, theme.primaryTextColor, 18f, dp)
                theme.isGlass -> LiquidGlassDrawable(theme, 20f, dp, highlighted = false, variant = GlassVariant.SURFACE, reducedTransparency = redTrans)
                else -> MusicThemeManager.expressiveSurfaceDrawable(theme, 20f, dp)
            }
            setPadding((10 * dp).toInt(), (10 * dp).toInt(), (12 * dp).toInt(), (10 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (12 * dp).toInt() }
        }
        val artBox = com.google.android.material.card.MaterialCardView(this).apply {
            radius = if (theme.isNothingMono) 10f * dp else 14f * dp
            strokeWidth = 0
            cardElevation = 0f
            layoutParams = LinearLayout.LayoutParams((48 * dp).toInt(), (48 * dp).toInt()).apply {
                marginEnd = (12 * dp).toInt()
            }
        }
        artBox.addView(ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            loadHdArtwork(tr.imageUrl, R.drawable.ic_music, theme.accentColor)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT)
        })
        heroRow.addView(artBox)
        val infoCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = (8 * dp).toInt()
            }
        }
        infoCol.addView(TextView(this).apply {
            text = tr.title
            textSize = 15f
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setTypeface(null, Typeface.BOLD)
            setTextColor(theme.primaryTextColor)
        })
        infoCol.addView(TextView(this).apply {
            text = tr.artist
            textSize = 12f
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setTextColor(theme.mutedTextColor)
            setPadding(0, (2 * dp).toInt(), 0, 0)
        })
        heroRow.addView(infoCol)
        heroRow.addView(TextView(this).apply {
            text = "Info ⓘ"
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
            setTextColor(theme.accentColor)
            background = MusicThemeManager.pillDrawable(
                ColorUtils.setAlphaComponent(theme.accentColor, 26),
                ColorUtils.setAlphaComponent(theme.accentColor, 130),
                12f,
                dp
            )
            setPadding((10 * dp).toInt(), (5 * dp).toInt(), (10 * dp).toInt(), (5 * dp).toInt())
            setOnClickListener {
                MusicHaptics.tick(it)
                dialog.dismiss()
                DotWaveDialogs.showSongDetailsDialog(this@MusicPlayerActivity, tr, stNow.videoOptions.isNotEmpty())
            }
        })
        root.addView(heroRow)

        // Top 3 Quick Action Tiles with Crisp Vector Icons
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (14 * dp).toInt() }
        }
        data class QuickTile(val icon: Int, val label: String, val act: () -> Unit)
        listOf(
            QuickTile(R.drawable.ic_shuffle, "Radio Mix") { dialog.dismiss(); playRandomFromPlayer() },
            QuickTile(R.drawable.ic_bookmark, "Add Playlist") { dialog.dismiss(); showAddToPlaylistDialog(tr) },
            QuickTile(R.drawable.ic_info, "Song DNA") { dialog.dismiss(); DotWaveDialogs.showSongDnaDialog(this, tr) }
        ).forEachIndexed { idx, qt ->
            val tile = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                background = MusicThemeManager.expressiveSurfaceDrawable(theme, if (theme.isNothingMono) 14f else 18f, dp)
                setPadding((8 * dp).toInt(), (11 * dp).toInt(), (8 * dp).toInt(), (11 * dp).toInt())
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx < 2) marginEnd = (8 * dp).toInt()
                }
                setOnClickListener { MusicHaptics.confirm(it); qt.act() }
            }
            tile.addView(ImageView(this).apply {
                setImageResource(qt.icon)
                imageTintList = ColorStateList.valueOf(theme.accentColor)
                layoutParams = LinearLayout.LayoutParams((20 * dp).toInt(), (20 * dp).toInt()).apply {
                    bottomMargin = (5 * dp).toInt()
                }
            })
            tile.addView(TextView(this).apply {
                text = qt.label
                gravity = Gravity.CENTER
                setTextColor(theme.primaryTextColor)
                textSize = 11.5f
                setTypeface(null, Typeface.BOLD)
            })
            topBar.addView(tile)
        }
        root.addView(topBar)

        data class OptionRow(
            val iconRes: Int,
            val title: String,
            val valuePill: String = "",
            val onClick: () -> Unit
        )

        val seekStyles = listOf("m3_wavy", "m3_pill", "apple_bar", "nothing_dots")
        val partySt = PartyRoomManager.roomState.value
        val sections = mutableListOf<Pair<String, List<OptionRow>>>()

        val visualSection = mutableListOf(
            OptionRow(R.drawable.ic_palette, "Now Playing Layout", layoutStyleLabel(playerStyle)) {
                dialog.dismiss()
                openPlayerStyleStudio()
            },
            OptionRow(R.drawable.ic_reels_flow, "DotPulse Stage", "Vertical") {
                dialog.dismiss()
                stopBgVideo()
                MusicFlowActivity.launch(this, stNow.queue, stNow.currentIndex)
            },
            OptionRow(R.drawable.ic_video_cam, "Fullscreen HD Video", if (stNow.videoOptions.isNotEmpty()) "HD" else "Search") {
                dialog.dismiss()
                enterVideoMode(stNow.videoOptions)
            },
            OptionRow(R.drawable.ic_lyrics, "Lyrics Style", lyricsStyleLabel(MusicThemeManager.getLyricsStyle(this))) {
                dialog.dismiss()
                val items = MusicThemeManager.lyricsStyles
                DotWaveDialogs.showSingleChoiceDialog(
                    ctx = this,
                    title = "Choose Lyrics Style",
                    subtitle = "Synchronized lyrics typography",
                    options = items.map { DotWaveDialogs.ChoiceOption(it.first, it.second) },
                    selectedId = MusicThemeManager.getLyricsStyle(this)
                ) { picked ->
                    MusicThemeManager.setLyricsStyle(this, picked.id)
                    binding.mpLyricsStylePill.text = "${picked.title} ▾"
                    loadedLyricsTrackId = ""
                    if (stageMode == StageMode.LYRICS) {
                        MusicPlayerController.state.value.currentTrack?.let { loadLyricsFor(it) }
                    } else {
                        setStageMode(StageMode.LYRICS)
                    }
                }
            },
            OptionRow(R.drawable.ic_p_tune, "Seekbar Wave Style", seekStyleLabel(MusicThemeManager.getSeekBarStyle(this))) {
                dialog.dismiss()
                val cur = MusicThemeManager.getSeekBarStyle(this)
                val next = seekStyles[(seekStyles.indexOf(cur) + 1) % seekStyles.size]
                MusicThemeManager.setSeekBarStyle(this, next)
                binding.mpSeekBar.seekStyle = next
                Toast.makeText(this, "Seekbar: ${seekStyleLabel(next)}", Toast.LENGTH_SHORT).show()
            }
        )
        sections.add("APPEARANCE & VIDEO" to visualSection)

        val audioSection = mutableListOf(
            OptionRow(R.drawable.ic_p_audio, "Audio Lab • Equalizer & FX") {
                dialog.dismiss(); MusicAudioFx.showSheet(this)
            },
            OptionRow(R.drawable.ic_speed, "Audio Stream Quality", MusicThemeManager.getAudioQuality(this).uppercase()) {
                dialog.dismiss(); showQualityDialog()
            },
            OptionRow(
                R.drawable.ic_loop,
                "Smooth Crossfade",
                MusicThemeManager.getCrossfadeSec(this).let { if (it == 0) "Off" else "${it}s" }
            ) {
                dialog.dismiss()
                val choices = listOf(0, 2, 4, 6)
                val curCf = MusicThemeManager.getCrossfadeSec(this)
                val nextCf = choices[(choices.indexOf(curCf) + 1) % choices.size]
                MusicThemeManager.setCrossfadeSec(this, nextCf)
                Toast.makeText(
                    this,
                    if (nextCf == 0) "Crossfade Off" else "Smooth Crossfade: ${nextCf}s",
                    Toast.LENGTH_SHORT
                ).show()
            },
            OptionRow(R.drawable.ic_timer, "Sleep Timer", if (MusicPlayerController.sleepTimerRemainingMs() > 0L) "Active" else "Off") {
                dialog.dismiss(); showSleepTimerDialog()
            }
        )
        sections.add("AUDIO & TIMERS" to audioSection)

        val toolsSection = mutableListOf<OptionRow>()
        if (partySt.active) {
            toolsSection.add(
                OptionRow(
                    R.drawable.ic_party,
                    if (partySt.isHost) "Broadcast to Party" else "Suggest to Party Host",
                    "#${partySt.roomCode}"
                ) {
                    dialog.dismiss()
                    PartyRoomManager.suggestOrPlayTrack(tr)
                    val toastTxt = if (partySt.isHost) {
                        "Synced '${tr.title}' with Party #${partySt.roomCode}"
                    } else {
                        "Sent '${tr.title}' for Host approval in #${partySt.roomCode}"
                    }
                    Toast.makeText(this, toastTxt, Toast.LENGTH_SHORT).show()
                }
            )
        }
        toolsSection.addAll(
            listOf(
                OptionRow(R.drawable.ic_queue_music, "Playback Queue", "${stNow.queue.size}") {
                    dialog.dismiss(); showQueueDialog()
                },
                OptionRow(R.drawable.ic_bookmark, "Save Queue as Playlist") {
                    dialog.dismiss()
                    val q = MusicPlayerController.state.value.queue
                    if (q.isEmpty()) {
                        Toast.makeText(this, "Queue is empty", Toast.LENGTH_SHORT).show()
                    } else {
                        val defaultName = "${tr.title.take(18)} Mix"
                        DotWaveDialogs.showTextInputDialog(
                            ctx = this,
                            title = "Save Queue as Playlist",
                            subtitle = "${q.size} tracks will be saved to Library",
                            hint = "Playlist name",
                            initialValue = defaultName,
                            positiveLabel = "Save Mix"
                        ) { name ->
                            val pl = MusicLibraryStore.createPlaylist(this, name)
                            q.forEach { song -> MusicLibraryStore.addTrackToPlaylist(this, pl.id, song) }
                            Toast.makeText(this, "Saved ${q.size} songs to \"$name\"", Toast.LENGTH_SHORT).show()
                        }
                    }
                },
                OptionRow(R.drawable.ic_person, "Artist Profile", tr.artist.substringBefore(",")) {
                    dialog.dismiss(); binding.mpArtist.performClick()
                },
                OptionRow(R.drawable.ic_refresh, "Reload Stream", "Fix Audio") {
                    dialog.dismiss()
                    if (tr.youtubeUrl.isNotBlank()) YouTubeNewPipeSource.invalidateCache(tr.youtubeUrl)
                    val q = MusicPlayerController.state.value.queue
                    val idx = MusicPlayerController.state.value.currentIndex.coerceAtLeast(0)
                    MusicPlayerController.playQueue(this, q.ifEmpty { listOf(tr) }, idx, MusicPlayerController.state.value.positionMs)
                },
                OptionRow(R.drawable.ic_share, "Share DotMelo App") {
                    dialog.dismiss(); DotWaveDialogs.showPlatformShareDialog(this)
                }
            )
        )
        sections.add("QUEUE & TOOLS" to toolsSection)

        val maxSheetH = (resources.displayMetrics.heightPixels * 0.56f).toInt()
        val scrollWrap = androidx.core.widget.NestedScrollView(this).apply {
            isNestedScrollingEnabled = true
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, maxSheetH)
        }
        val sectionsCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        sections.forEach { (hdr, rows) ->
            sectionsCol.addView(TextView(this).apply {
                text = hdr
                textSize = 10.5f
                letterSpacing = 0.08f
                typeface = if (theme.isNothingMono) Typeface.MONOSPACE else Typeface.DEFAULT_BOLD
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(theme.accentColor)
                setPadding((4 * dp).toInt(), (4 * dp).toInt(), (4 * dp).toInt(), (6 * dp).toInt())
            })
            val groupCard = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = MusicThemeManager.cardDrawable(theme, if (theme.isNothingMono) 16f else 20f, dp)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (12 * dp).toInt() }
            }
            rows.forEachIndexed { idx, rowSpec ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding((12 * dp).toInt(), (11 * dp).toInt(), (14 * dp).toInt(), (11 * dp).toInt())
                    setOnClickListener { MusicHaptics.tick(it); rowSpec.onClick() }
                }
                val iconBox = FrameLayout(this).apply {
                    background = MusicThemeManager.pillDrawable(
                        ColorUtils.setAlphaComponent(theme.accentColor, if (theme.isLight) 22 else 34),
                        ColorUtils.setAlphaComponent(theme.strokeColor, 100),
                        11f,
                        dp
                    )
                    layoutParams = LinearLayout.LayoutParams((34 * dp).toInt(), (34 * dp).toInt()).apply {
                        marginEnd = (12 * dp).toInt()
                    }
                }
                iconBox.addView(ImageView(this).apply {
                    setImageResource(rowSpec.iconRes)
                    imageTintList = ColorStateList.valueOf(theme.accentColor)
                    layoutParams = FrameLayout.LayoutParams((17 * dp).toInt(), (17 * dp).toInt(), Gravity.CENTER)
                })
                row.addView(iconBox)
                row.addView(TextView(this).apply {
                    text = rowSpec.title
                    textSize = 13.5f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(theme.primaryTextColor)
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = (8 * dp).toInt()
                    }
                })
                if (rowSpec.valuePill.isNotBlank()) {
                    row.addView(TextView(this).apply {
                        text = rowSpec.valuePill
                        textSize = 10.5f
                        maxLines = 1
                        setTypeface(null, Typeface.BOLD)
                        setTextColor(theme.mutedTextColor)
                        background = MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 10f, dp)
                        setPadding((8 * dp).toInt(), (3 * dp).toInt(), (8 * dp).toInt(), (3 * dp).toInt())
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { marginEnd = (6 * dp).toInt() }
                    })
                }
                row.addView(TextView(this).apply {
                    text = "›"
                    textSize = 16f
                    setTextColor(theme.mutedTextColor)
                })
                groupCard.addView(row)
                if (idx < rows.lastIndex) {
                    groupCard.addView(View(this).apply {
                        setBackgroundColor(ColorUtils.setAlphaComponent(theme.strokeColor, 120))
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            (1 * dp).toInt().coerceAtLeast(1)
                        ).apply {
                            marginStart = (58 * dp).toInt()
                            marginEnd = (14 * dp).toInt()
                        }
                    })
                }
            }
            sectionsCol.addView(groupCard)
        }
        scrollWrap.addView(sectionsCol)
        root.addView(scrollWrap)

        dialog.setContentView(root)
        DotWaveDialogs.attachGlassSheetPhysics(dialog, root, this)
        dialog.show()
    }

    private fun applySmartArtworkFraming() {
        val dp = resources.displayMetrics.density
        val screenH = resources.displayMetrics.heightPixels
        val isArcDial = playerStyle == "arc_dial"
        val isMaterial = playerStyle == "material_you"
        val isLiquidGlass = playerStyle == "liquid_glass"
        val bleedH = (screenH * (if (isLiquidGlass) 0.84f else if (isMaterial) 0.68f else 0.63f)).toInt().coerceAtLeast((420 * dp).toInt())

        val backdropLp = binding.mpEdgeBleedBackdrop.layoutParams as android.widget.FrameLayout.LayoutParams
        backdropLp.height = if (isLiquidGlass) screenH else (screenH * 0.72f).toInt().coerceAtLeast((450 * dp).toInt())
        binding.mpEdgeBleedBackdrop.layoutParams = backdropLp

        // Keep Liquid Glass, Material 3 & Arc Horizon full-width edge-bleed with zero hard edges
        val bleedArtLp = binding.mpEdgeBleedArt.layoutParams as android.widget.FrameLayout.LayoutParams
        bleedArtLp.height = bleedH
        bleedArtLp.topMargin = 0
        binding.mpEdgeBleedArt.setPadding(0, 0, 0, 0)
        binding.mpEdgeBleedArt.scaleType = ImageView.ScaleType.CENTER_CROP
        binding.mpEdgeBleedArt.layoutParams = bleedArtLp

        if (isWideArtwork && !isMaterial && !isArcDial && !isLiquidGlass) {
            val pad = (6 * dp).toInt()
            binding.mpArtwork.scaleType = ImageView.ScaleType.FIT_CENTER
            binding.mpArtwork.setPadding(pad, pad, pad, pad)
            binding.mpArtBackdrop.isVisible = true
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                binding.mpArtBackdrop.setRenderEffect(RenderEffect.createBlurEffect(34f, 34f, Shader.TileMode.CLAMP))
            }
        } else {
            binding.mpArtwork.scaleType = ImageView.ScaleType.CENTER_CROP
            binding.mpArtwork.setPadding(0, 0, 0, 0)
            binding.mpArtBackdrop.isVisible = false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                binding.mpArtBackdrop.setRenderEffect(null)
            }
        }
    }

    private fun extractArtworkGlow(url: String) {
        lifecycleScope.launch {
            val req = ImageRequest.Builder(this@MusicPlayerActivity)
                .data(url)
                .allowHardware(false)
                .size(220)
                .build()
            val res = imageLoader.execute(req)
            val bmp = (res as? SuccessResult)?.drawable?.let { (it as? BitmapDrawable)?.bitmap } ?: return@launch
            val aspect = bmp.width.toFloat() / bmp.height.coerceAtLeast(1).toFloat()
            val wide = aspect > 1.22f
            if (!isDestroyed) {
                binding.mpTurntableVinylView.setArtworkBitmap(bmp)
                if (wide != isWideArtwork) {
                    isWideArtwork = wide
                    applySmartArtworkFraming()
                }
            }
            val allowPalette = !theme.isNothingMono || playerStyle in listOf("vinyl_turntable", "arc_dial", "material_you", "liquid_glass")
            if (!allowPalette) return@launch
            Palette.from(bmp).generate { palette ->
                if (palette == null || isDestroyed) return@generate
                val vib = palette.getVibrantColor(palette.getDominantColor(theme.accentColor))
                val muted = palette.getDarkMutedColor(palette.getMutedColor(theme.accentEndColor))
                if (theme.isLight) {
                    dynamicAccentTop = ColorUtils.blendARGB(theme.bgTopColor, vib, 0.22f)
                    dynamicAccentMid = ColorUtils.blendARGB(theme.bgBottomColor, muted, 0.12f)
                } else {
                    dynamicAccentTop = ColorUtils.blendARGB(theme.bgTopColor, vib, 0.52f)
                    dynamicAccentMid = ColorUtils.blendARGB(theme.bgBottomColor, muted, 0.34f)
                }
                applyDynamicThemeBackground()
            }
        }
    }

    private fun preloadLyricsFor(track: MusicTrack) {
        lifecycleScope.launch {
            val fetched = MusicRepository.fetchLyrics(track)
            if (isDestroyed) return@launch
            preloadedStageLyricsTrackId = track.id
            preloadedStageLyrics = fetched
            val st = MusicPlayerController.state.value
            if (st.currentTrack?.id == track.id) {
                updateInlineStageLyrics(st.positionMs, track)
            }
        }
    }

    private fun updateInlineStageLyrics(posMs: Long, tr: MusicTrack) {
        val data = when {
            loadedLyricsTrackId == tr.id && (currentLyrics.syncedLines.isNotEmpty() || currentLyrics.plainLyrics.isNotBlank()) -> currentLyrics
            preloadedStageLyricsTrackId == tr.id -> preloadedStageLyrics
            else -> LyricsData()
        }
        if (data.syncedLines.isNotEmpty()) {
            val idx = data.syncedLines.indexOfLast { it.timeMs <= posMs + 180L }
            val activeIdx = if (idx >= 0) idx else 0
            val curText = data.syncedLines[activeIdx].text
            val nextText = data.syncedLines.getOrNull(activeIdx + 1)?.text.orEmpty()
            binding.mpInlineLyricSnippet.text = "$curText  ›"
            binding.mpStageInlineLyricPrimary.text = curText
            binding.mpStageInlineLyricPrimary.textSize = 20f
            binding.mpStageInlineLyricPrimary.alpha = 1f
            binding.mpStageInlineLyricSub.text = nextText
            binding.mpStageInlineLyricSub.isVisible = nextText.isNotBlank()
        } else if (data.plainLyrics.isNotBlank()) {
            val lines = data.plainLyrics.lineSequence().map { it.trim() }.filter { it.isNotBlank() }.toList()
            val first = lines.firstOrNull().orEmpty().ifBlank { "♪ Tap for Lyrics" }
            val second = lines.getOrNull(1).orEmpty()
            binding.mpInlineLyricSnippet.text = "$first  ›"
            binding.mpStageInlineLyricPrimary.text = first
            binding.mpStageInlineLyricPrimary.textSize = 19f
            binding.mpStageInlineLyricPrimary.alpha = 1f
            binding.mpStageInlineLyricSub.text = second
            binding.mpStageInlineLyricSub.isVisible = second.isNotBlank()
        } else {
            binding.mpInlineLyricSnippet.text = "♪ Tap for Lyrics  ›"
            binding.mpStageInlineLyricPrimary.text = "♪ Tap for synced lyrics  ›"
            binding.mpStageInlineLyricPrimary.textSize = 14.5f
            binding.mpStageInlineLyricPrimary.alpha = 0.78f
            binding.mpStageInlineLyricSub.isVisible = false
        }
    }

    private fun loadLyricsFor(track: MusicTrack) {
        binding.mpLyricsTrackTitle.text = track.title
        binding.mpLyricsTrackSub.text = "${track.artist} • Fetching synced lyrics..."
        if (track.imageUrl.isNotBlank()) {
            binding.mpLyricsTrackArt.loadHdArtwork(track.imageUrl, R.drawable.ic_music, theme.accentColor)
        } else {
            binding.mpLyricsTrackArt.setImageResource(R.drawable.ic_music)
        }
        if (track.id == loadedLyricsTrackId && (currentLyrics.syncedLines.isNotEmpty() || currentLyrics.plainLyrics.isNotBlank())) {
            val prov = if (currentLyrics.syncedLines.isNotEmpty()) "Synchronized Lyrics" else "Lyrics Studio"
            binding.mpLyricsTrackSub.text = "${track.artist} • $prov"
            return
        }
        loadedLyricsTrackId = track.id
        val dp = resources.displayMetrics.density
        binding.mpLyricsContainer.removeAllViews()
        lyricRows.clear()
        binding.mpLyricsContainer.addView(TextView(this).apply {
            text = "Fetching lyrics..."
            val onDarkLyr = (videoBgEnabled && bgVideoFrameRendered) || !theme.isLight
            setTextColor(if (onDarkLyr) Color.parseColor("#B8FFFFFF") else theme.mutedTextColor)
            textSize = 15f
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding((6 * dp).toInt(), (48 * dp).toInt(), 0, 0)
        })

        lifecycleScope.launch {
            val data = MusicRepository.fetchLyrics(track)
            if (loadedLyricsTrackId != track.id || isDestroyed) return@launch
            currentLyrics = data
            val srcLabel = if (data.syncedLines.isNotEmpty()) "Synchronized Lyrics (${data.syncedLines.size} lines)" else "Plain Lyrics"
            binding.mpLyricsTrackSub.text = "${track.artist} • $srcLabel"
            binding.mpLyricsContainer.removeAllViews()
            lyricRows.clear()
            val onDarkLyr = (videoBgEnabled && bgVideoFrameRendered) || !theme.isLight
            when {
                data.syncedLines.isNotEmpty() -> {
                    val lStyle = MusicThemeManager.getLyricsStyle(this@MusicPlayerActivity)
                    lastAnimatedLyricIdx = -1
                    for (line in data.syncedLines) {
                        val align = when (lStyle) {
                            "spotify_bold", "typewriter_mono" -> Gravity.START
                            else -> Gravity.CENTER_HORIZONTAL
                        }
                        val tv = TextView(this@MusicPlayerActivity).apply {
                            text = line.text
                            setTextColor(
                                if (onDarkLyr) Color.parseColor("#A0FFFFFF")
                                else ColorUtils.setAlphaComponent(theme.primaryTextColor, 155)
                            )
                            typeface = if (lStyle == "typewriter_mono") android.graphics.Typeface.MONOSPACE else android.graphics.Typeface.DEFAULT
                            textSize = if (lStyle == "spotify_bold") 20f else 18f
                            gravity = align
                            setLineSpacing(6f * dp, 1f)
                            setPadding((14 * dp).toInt(), (10 * dp).toInt(), (14 * dp).toInt(), (10 * dp).toInt())
                            layoutParams = LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.MATCH_PARENT,
                                LinearLayout.LayoutParams.WRAP_CONTENT
                            ).apply { bottomMargin = (6 * dp).toInt() }
                            setOnClickListener {
                                MusicHaptics.tick(it)
                                MusicPlayerController.seekTo(line.timeMs)
                            }
                            setOnLongClickListener {
                                MusicHaptics.confirm(it)
                                val send = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_TEXT, "\"${line.text}\"\n— ${track.title} by ${track.artist}")
                                }
                                startActivity(Intent.createChooser(send, "Share Lyric Quote"))
                                true
                            }
                        }
                        binding.mpLyricsContainer.addView(tv)
                        lyricRows.add(line.timeMs to tv)
                    }
                    highlightLyricsLine(MusicPlayerController.state.value.positionMs)
                    binding.mpLyricsScroll.post {
                        if (!isDestroyed && loadedLyricsTrackId == track.id) {
                            lastAnimatedLyricIdx = -1
                            highlightLyricsLine(MusicPlayerController.state.value.positionMs)
                        }
                    }
                }
                data.plainLyrics.isNotBlank() -> {
                    val ink = if (onDarkLyr) Color.WHITE else theme.primaryTextColor
                    binding.mpLyricsContainer.addView(TextView(this@MusicPlayerActivity).apply {
                        text = data.plainLyrics
                        setTextColor(ink)
                        textSize = 17.5f
                        gravity = Gravity.CENTER_HORIZONTAL
                        setLineSpacing(8f * dp, 1f)
                        setPadding((16 * dp).toInt(), (12 * dp).toInt(), (16 * dp).toInt(), (12 * dp).toInt())
                    })
                }
                else -> {
                    val retryWrap = LinearLayout(this@MusicPlayerActivity).apply {
                        orientation = LinearLayout.VERTICAL
                        gravity = Gravity.CENTER_HORIZONTAL
                        setPadding(0, (48 * dp).toInt(), 0, 0)
                    }
                    retryWrap.addView(TextView(this@MusicPlayerActivity).apply {
                        text = "Lyrics unavailable right now"
                        setTextColor(if (onDarkLyr) Color.parseColor("#B8FFFFFF") else theme.mutedTextColor)
                        textSize = 15f
                        gravity = Gravity.CENTER
                    })
                    retryWrap.addView(TextView(this@MusicPlayerActivity).apply {
                        text = "↻ Retry Lyrics"
                        textSize = 12.5f
                        setTypeface(null, android.graphics.Typeface.BOLD)
                        setTextColor(MusicThemeManager.ctaTextColor(theme))
                        background = MusicThemeManager.ctaDrawable(theme, 14f, dp)
                        setPadding((14 * dp).toInt(), (8 * dp).toInt(), (14 * dp).toInt(), (8 * dp).toInt())
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { topMargin = (12 * dp).toInt() }
                        setOnClickListener {
                            MusicHaptics.tick(it)
                            loadedLyricsTrackId = ""
                            loadLyricsFor(track)
                        }
                    })
                    binding.mpLyricsContainer.addView(retryWrap)
                }
            }
        }
    }

    private fun highlightLyricsLine(posMs: Long) {
        val lines = currentLyrics.syncedLines
        if (lines.isEmpty() || lyricRows.size != lines.size) return
        val dp = resources.displayMetrics.density
        val lStyle = MusicThemeManager.getLyricsStyle(this)
        val isLeftAligned = lStyle == "spotify_bold" || lStyle == "typewriter_mono"
        var activeIdx = lines.indexOfLast { it.timeMs <= posMs + 180L }
        if (activeIdx < 0) activeIdx = 0
        val autoScroll = MusicThemeManager.getAutoLyrics(this) && !lyricsUserScrolled
        val lineChanged = activeIdx != lastAnimatedLyricIdx
        lastAnimatedLyricIdx = activeIdx

        val onDarkSurface = binding.mpBgVideoWrap.isVisible || !theme.isLight
        lyricRows.forEachIndexed { idx, (_, tv) ->
            val active = idx == activeIdx
            val dist = kotlin.math.abs(idx - activeIdx)
            val activeCol = when {
                lStyle == "karaoke_glow" -> MusicThemeManager.ctaTextColor(theme)
                lStyle == "typewriter_mono" -> if (theme.isNothingMono) Color.parseColor("#FF4550") else theme.accentColor
                onDarkSurface -> Color.WHITE
                else -> Color.parseColor("#0A0A0C")
            }
            val mutedCol = when {
                onDarkSurface -> if (dist == 1) Color.parseColor("#DDE6F4") else Color.parseColor("#9AA6BA")
                else -> if (dist == 1) Color.parseColor("#334155") else Color.parseColor("#64748B")
            }
            tv.setTextColor(if (active) activeCol else mutedCol)
            tv.textSize = when {
                active && lStyle == "spotify_bold" -> 25.5f
                active && lStyle == "apple_float" -> 25f
                active -> 24f
                dist == 1 -> 18.5f
                else -> 16f
            }
            tv.typeface = when (lStyle) {
                "typewriter_mono" -> Typeface.MONOSPACE
                else -> Typeface.DEFAULT
            }.let { tf ->
                Typeface.create(tf, if (active || dist == 1) Typeface.BOLD else Typeface.NORMAL)
            }
            if (lineChanged) {
                tv.pivotX = if (isLeftAligned) 12f * dp else tv.width / 2f
                tv.pivotY = tv.height / 2f
                val targetAlpha = when {
                    active -> 1f
                    dist == 1 -> 0.78f
                    dist == 2 -> 0.54f
                    else -> 0.38f
                }
                val targetScale = if (active) 1.04f else if (dist == 1) 0.99f else 0.96f
                tv.animate()
                    .alpha(targetAlpha)
                    .scaleX(targetScale)
                    .scaleY(targetScale)
                    .setDuration(260L)
                    .setInterpolator(DecelerateInterpolator(1.5f))
                    .start()
            }
            val dynArtTint = dynamicAccentTop ?: theme.accentColor
            tv.background = when {
                !active -> null
                lStyle == "glass_halo" -> LiquidGlassDrawable(theme, 20f, dp, highlighted = true)
                lStyle == "karaoke_glow" -> MusicThemeManager.ctaDrawable(theme, 20f, dp)
                lStyle == "typewriter_mono" -> DotBorderDrawable(
                    fillColor = ColorUtils.setAlphaComponent(theme.accentColor, if (onDarkSurface) 24 else 18),
                    dotStrokeColor = theme.accentColor,
                    radiusDp = 16f,
                    density = dp,
                    dotSizeDp = 1.5f,
                    dotGapDp = 3.6f
                )
                lStyle == "spotify_bold" -> GradientDrawable(
                    GradientDrawable.Orientation.LEFT_RIGHT,
                    intArrayOf(
                        ColorUtils.setAlphaComponent(dynArtTint, if (onDarkSurface) 44 else 28),
                        Color.TRANSPARENT
                    )
                ).apply { cornerRadius = 18f * dp }
                lStyle == "cinema_sub" -> GradientDrawable(
                    GradientDrawable.Orientation.LEFT_RIGHT,
                    intArrayOf(Color.TRANSPARENT, ColorUtils.setAlphaComponent(if (onDarkSurface) Color.BLACK else Color.WHITE, 185), Color.TRANSPARENT)
                ).apply { cornerRadius = 16f * dp }
                // Apple Sing / Glow uses clean typographic hierarchy + subtle luminous pill wash (no heavy dark box)
                lStyle == "apple_float" -> GradientDrawable().apply {
                    setColor(ColorUtils.setAlphaComponent(if (onDarkSurface) Color.WHITE else theme.accentColor, if (onDarkSurface) 18 else 14))
                    cornerRadius = 18f * dp
                }
                else -> null
            }
            if (active && autoScroll && lineChanged) {
                binding.mpLyricsScroll.post {
                    if (!isDestroyed && binding.mpLyricsScroll.height > 0) {
                        val targetY = (tv.top + (tv.height / 2) - (binding.mpLyricsScroll.height * 0.36f).toInt()).coerceAtLeast(0)
                        ObjectAnimator.ofInt(binding.mpLyricsScroll, "scrollY", binding.mpLyricsScroll.scrollY, targetY).apply {
                            duration = 380L
                            interpolator = DecelerateInterpolator(1.65f)
                            start()
                        }
                    }
                }
            }
        }
    }

    private fun showSleepTimerDialog() {
        DotWaveDialogs.showAnimatedSleepTimerDialog(this)
    }

    private fun downloadTrack(tr: MusicTrack) {
        val targetUrl = tr.downloadTargetUrl()
        if (targetUrl.isBlank() || tr.localUri.isNotBlank()) {
            Toast.makeText(this, "Already offline or stream unavailable", Toast.LENGTH_SHORT).show()
            return
        }
        OfflineDownloadManager.enqueueDownload(
            context = this,
            title = tr.title,
            showTitle = tr.artist,
            posterUrl = tr.imageUrl,
            streamUrl = targetUrl,
            referer = "",
            subtitles = emptyList(),
            isShort = false,
            isAudio = true
        )
    }

    private fun formatTimeMs(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        return String.format("%d:%02d", totalSec / 60L, totalSec % 60L)
    }

    private fun setupVideoHudClicks() {
        binding.mpVidPipBtn.isVisible = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
        binding.mpVidSeekBar.seekStyle = "apple_bar"
        binding.mpVidSeekBar.activeColor = theme.accentColor
        binding.mpVidSeekBar.trackColor = Color.parseColor("#66FFFFFF")
        binding.mpVidSeekBar.thumbColor = Color.WHITE

        binding.mpVideoOverlay.setOnClickListener {
            if (binding.mpVideoHud.visibility == View.VISIBLE) {
                videoHandler.removeCallbacks(hideHudRunnable)
                binding.mpVideoHud.visibility = View.GONE
            } else {
                showVideoHudTemporarily()
            }
        }
        binding.mpVidToAudioBtn.setOnClickListener {
            exitVideoMode(resumeAudio = true)
        }
        binding.mpVidPlayPauseBtn.setOnClickListener {
            showVideoHudTemporarily()
            videoPlayer?.let { vp ->
                if (vp.isPlaying) vp.pause() else vp.play()
            }
        }
        binding.mpVidPrevBtn.setOnClickListener {
            showVideoHudTemporarily()
            MusicPlayerController.skipPrevious()
            MusicPlayerController.pauseForVideoHandoff()
        }
        binding.mpVidNextBtn.setOnClickListener {
            showVideoHudTemporarily()
            MusicPlayerController.skipNext()
            MusicPlayerController.pauseForVideoHandoff()
        }
        binding.mpVidQualityBtn.setOnClickListener {
            showVideoHudTemporarily()
            showVideoQualityDialog()
        }
        binding.mpVidFullscreenBtn.setOnClickListener {
            showVideoHudTemporarily()
            isVideoFullscreen = !isVideoFullscreen
            requestedOrientation = if (isVideoFullscreen) {
                ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            } else {
                ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            }
        }
        binding.mpVidPipBtn.setOnClickListener {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                runCatching {
                    val params = PictureInPictureParams.Builder()
                        .setAspectRatio(Rational(16, 9))
                        .build()
                    enterPictureInPictureMode(params)
                }
            }
        }
        binding.mpVidSeekBar.onSeekListener = { prog, fromUser, isFinished ->
            if (fromUser) {
                showVideoHudTemporarily()
                val vp = videoPlayer
                if (vp != null) {
                    val dur = vp.duration.coerceAtLeast(1L)
                    val target = (dur * prog) / 1000L
                    binding.mpVidElapsed.text = formatTimeMs(target)
                    if (isFinished) {
                        vp.seekTo(target)
                    }
                }
            }
        }
    }

    private fun showVideoHudTemporarily() {
        binding.mpVideoHud.visibility = View.VISIBLE
        binding.mpVideoHud.alpha = 1f
        videoHandler.removeCallbacks(hideHudRunnable)
        videoHandler.postDelayed(hideHudRunnable, 3400L)
    }

    private fun isInPictureInPictureModeNow(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && isInPictureInPictureMode

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        binding.mpVideoHud.isVisible = !isInPictureInPictureMode
    }

    private fun enterVideoMode(options: List<YouTubeNewPipeSource.VideoQualityOption>) {
        val st = MusicPlayerController.state.value
        val tr = st.currentTrack ?: return
        val launchIntent = MusicVideoLauncher.buildIntent(
            this,
            tr,
            options,
            st.positionMs,
            allowOnDemandResolve = true
        ) ?: return
        stopBgVideo()
        cinemaVideoResultLauncher.launch(launchIntent)
        @Suppress("DEPRECATION")
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
    }

    private fun scheduleLetterboxCropCheck(delayMs: Long) {
        videoHandler.postDelayed(letterboxScanRunnable, delayMs)
    }

    private fun detectAndCropBakedLetterbox() {
        if (isDestroyed || !binding.mpBgVideoWrap.isVisible || bgVideoPlayer == null) return
        val tv = binding.mpBgVideoView.videoSurfaceView as? TextureView ?: return
        val bmp = runCatching { tv.getBitmap(48, 48) }.getOrNull() ?: return
        try {
            val cols = intArrayOf(6, 14, 21, 27, 34, 42)
            fun isBarRow(y: Int): Boolean {
                var darkCount = 0
                for (x in cols) {
                    val c = bmp.getPixel(x, y)
                    val maxCh = maxOf(Color.red(c), Color.green(c), Color.blue(c))
                    if (maxCh < 26) darkCount++
                }
                return darkCount >= 5
            }

            var topBars = 0
            while (topBars < 15 && isBarRow(topBars)) topBars++

            var bottomBars = 0
            while (bottomBars < 15 && isBarRow(47 - bottomBars)) bottomBars++

            val totalBars = topBars + bottomBars
            if (topBars >= 2 && bottomBars >= 2 && totalBars in 4..20 && kotlin.math.abs(topBars - bottomBars) <= 5) {
                // Verify the middle region actually has bright video content (not a fade-to-black frame)
                var brightRows = 0
                for (y in (topBars + 1) until (47 - bottomBars)) {
                    var rowMax = 0
                    for (x in cols) {
                        val c = bmp.getPixel(x, y)
                        rowMax = maxOf(rowMax, Color.red(c), Color.green(c), Color.blue(c))
                    }
                    if (rowMax >= 38) brightRows++
                }
                if (brightRows >= 8) {
                    val activeFraction = ((48 - totalBars).toFloat() / 48f).coerceIn(0.58f, 0.96f)
                    val targetScale = ((1.03f / activeFraction)).coerceIn(1.06f, 1.52f)
                    val viewH = binding.mpBgVideoView.height.toFloat().coerceAtLeast(1f)
                    val shiftY = ((bottomBars - topBars) / 96f) * viewH * targetScale
                    if (targetScale > detectedLetterboxScale + 0.03f) {
                        detectedLetterboxScale = targetScale
                        binding.mpBgVideoView.animate()
                            .scaleX(targetScale)
                            .scaleY(targetScale)
                            .translationY(shiftY)
                            .setDuration(240L)
                            .start()
                    }
                }
            }
        } finally {
            bmp.recycle()
        }
    }

    private fun rvFallbackView(): View = binding.mpBottomQueueBtn

    private fun applyArtworkStageVisibility() {
        val stNow = MusicPlayerController.state.value
        val waitingForVideo = videoBgEnabled && !isVideoMode && !bgVideoFrameRendered && stNow.currentTrack?.localUri.isNullOrBlank() &&
            (stNow.isVideoSearching || stNow.videoOptions.isNotEmpty())
        val isEdgeStage = playerStyle in listOf("vinyl_turntable", "arc_dial", "material_you") && !bgVideoFrameRendered
        val isFullBleed = !bgVideoFrameRendered && !isEdgeStage && (playerStyle == "liquid_glass" || theme.isGlass || (stageMode == StageMode.LYRICS && !theme.isNothingMono))
        val showArt = stageMode == StageMode.ARTWORK && !bgVideoFrameRendered
        applyPlayerStyleGeometry()
        binding.mpBgVideoShimmer.isVisible = showArt && waitingForVideo && !isEdgeStage
        binding.mpBgVideoLoadingPill.isVisible = showArt && waitingForVideo
        binding.mpFullBleedWrap.isVisible = isFullBleed
    }

    private fun refreshBgVideoButtonAppearance(dp: Float, stNow: MusicPlaybackState) {
        val isShowing = videoBgEnabled && !isVideoMode && bgVideoFrameRendered && bgVideoPlayer != null
        updateTopAndModeChrome(isShowing)
        binding.mpVideoBgToggleBtn.text = when {
            !videoBgEnabled -> "Video"
            isShowing -> "Artwork"
            else -> "..."
        }
        val primaryInk = if (isShowing) Color.WHITE else theme.primaryTextColor
        binding.mpVideoBgToggleBtn.background = if (isShowing) {
            MusicThemeManager.ctaDrawable(theme, 14f, dp)
        } else {
            MusicThemeManager.pillDrawable(
                ColorUtils.setAlphaComponent(theme.surfaceColor, if (theme.isLight) 232 else 186),
                ColorUtils.setAlphaComponent(theme.strokeColor, 165),
                14f,
                dp
            )
        }
        binding.mpVideoBgToggleBtn.setTextColor(
            if (isShowing) MusicThemeManager.ctaTextColor(theme) else primaryInk
        )
    }

    private fun revealRenderedBgVideo() {
        if (isDestroyed || !videoBgEnabled || isVideoMode) return
        val dp = resources.displayMetrics.density
        bgVideoFrameRendered = true
        binding.mpBgVideoShimmer.isVisible = false
        binding.mpBgVideoLoadingPill.isVisible = false
        binding.mpArtCard.isVisible = false
        binding.mpArtGlow.isVisible = false
        binding.mpVinylDiscWrap.isVisible = false
        binding.mpNothingDotMatrix.isVisible = false
        binding.mpFullBleedWrap.isVisible = false
        binding.mpEdgeBleedArtWrap.isVisible = false
        binding.mpTurntableVinylView.isVisible = false
        applyPlayerStyleGeometry()
        binding.mpBgVideoWrap.animate().cancel()
        if (binding.mpBgVideoWrap.visibility != View.VISIBLE) {
            binding.mpBgVideoWrap.alpha = 0f
            binding.mpBgVideoWrap.visibility = View.VISIBLE
        }
        binding.mpBgVideoWrap.animate().alpha(1f).setDuration(260L).start()
        applyDynamicThemeBackground()
        val stNow = MusicPlayerController.state.value
        refreshBgVideoButtonAppearance(dp, stNow)
        if (stageMode == StageMode.LYRICS && currentLyrics.syncedLines.isNotEmpty()) {
            lastAnimatedLyricIdx = -1
            highlightLyricsLine(stNow.positionMs)
        }
    }

    @OptIn(UnstableApi::class)
    private fun updateBgVideoState(trackId: String, options: List<YouTubeNewPipeSource.VideoQualityOption>) {
        val dp = resources.displayMetrics.density
        val stNow = MusicPlayerController.state.value
        val audioReady = !stNow.isBuffering || stNow.positionMs > 0L || stNow.isPlaying
        val shouldPlayBgVideo = videoBgEnabled &&
            !isVideoMode &&
            options.isNotEmpty() &&
            audioReady

        if (!videoBgEnabled || isVideoMode || options.isEmpty()) {
            stopBgVideo()
            applyArtworkStageVisibility()
            applyDynamicThemeBackground()
            refreshBgVideoButtonAppearance(dp, stNow)
            if (stageMode == StageMode.LYRICS && currentLyrics.syncedLines.isNotEmpty()) {
                lastAnimatedLyricIdx = -1
                highlightLyricsLine(stNow.positionMs)
            }
            return
        }

        if (!shouldPlayBgVideo) {
            if (activeBgTrackId != trackId) stopBgVideo()
            refreshBgVideoButtonAppearance(dp, stNow)
            return
        }

        // Prioritize fast, hardware-decodable streams matching network speed tier
        val available = options.filterNot { it.videoUrl in triedBgUrls }.ifEmpty { options }
        val capHeight = RegionNetworkHelper.getSpeedTier(this).maxVideoHeight
        val cappedPool = available.filter { it.height <= capHeight }.ifEmpty { available }
        val pick = cappedPool
            .sortedWith(
                compareByDescending<YouTubeNewPipeSource.VideoQualityOption> { it.isMuxed }
                    .thenByDescending { it.height in 480..720 }
                    .thenByDescending { it.height.coerceAtMost(1080) }
            )
            .firstOrNull()
            ?: return

        binding.mpBgVideoView.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM
        binding.mpBgVideoView.alpha = 1.0f

        val isPlayingNow = stNow.isPlaying || stNow.isBuffering
        if (activeBgTrackId == trackId && activeBgVideoUrl == pick.videoUrl && bgVideoPlayer != null) {
            if (binding.mpBgVideoView.player !== bgVideoPlayer) {
                binding.mpBgVideoView.player = bgVideoPlayer
            }
            if (bgVideoPlayer?.playbackState == Player.STATE_IDLE) {
                bgVideoPlayer?.prepare()
            }
            bgVideoPlayer?.playWhenReady = isPlayingNow
            if (bgVideoFrameRendered || bgVideoPlayer?.playbackState == Player.STATE_READY) {
                revealRenderedBgVideo()
            } else {
                // Keep VISIBLE at 0.01f alpha so TextureView keeps its SurfaceTexture attached and fires onRenderedFirstFrame()
                binding.mpBgVideoWrap.visibility = View.VISIBLE
                binding.mpBgVideoWrap.alpha = 0.01f
                applyArtworkStageVisibility()
                refreshBgVideoButtonAppearance(dp, stNow)
            }
            return
        }

        if (activeBgTrackId != trackId) {
            triedBgUrls.clear()
            pendingBgResumeMs = -1L
            bgReResolveTrackId = ""
        }
        // Keep VISIBLE at 0.01f alpha so Android attaches TextureView SurfaceTexture and fires onRenderedFirstFrame()!
        bgVideoFrameRendered = false
        binding.mpBgVideoWrap.animate().cancel()
        binding.mpBgVideoWrap.visibility = View.VISIBLE
        binding.mpBgVideoWrap.alpha = 0.01f
        applyArtworkStageVisibility()
        refreshBgVideoButtonAppearance(dp, stNow)

        detectedLetterboxScale = 1.04f
        binding.mpBgVideoView.animate().cancel()
        binding.mpBgVideoView.scaleX = detectedLetterboxScale
        binding.mpBgVideoView.scaleY = detectedLetterboxScale
        binding.mpBgVideoView.translationY = 0f

        activeBgTrackId = trackId
        activeBgVideoUrl = pick.videoUrl
        val bp = bgVideoPlayer ?: run {
            val okFactory = OkHttpDataSource.Factory(NetClient.videoClient)
            val resolving = ResolvingDataSource.Factory(okFactory) { spec ->
                val hdrs = YouTubeNewPipeSource.mediaHeadersForUrl(spec.uri.toString())
                spec.buildUpon().setHttpRequestHeaders(spec.httpRequestHeaders + hdrs).build()
            }
            val chunked = YouTubeChunkedDataSource.Factory(resolving, 2L * 1024L * 1024L)
            val msFactory = DefaultMediaSourceFactory(DefaultDataSource.Factory(this, chunked))
                .setLoadErrorHandlingPolicy(DefaultLoadErrorHandlingPolicy(3))
            val trackSelector = DefaultTrackSelector(this).apply {
                setParameters(
                    buildUponParameters()
                        .setMaxVideoSize(1920, 1080)
                        .setMaxVideoBitrate(24_000_000)
                        .setForceHighestSupportedBitrate(true)
                )
            }
            val loadControl = DefaultLoadControl.Builder()
                .setBufferDurationsMs(6_000, 18_000, 200, 600)
                .setPrioritizeTimeOverSizeThresholds(true)
                .build()
            ExoPlayer.Builder(this)
                .setTrackSelector(trackSelector)
                .setMediaSourceFactory(msFactory)
                .setLoadControl(loadControl)
                .build()
                .also { created ->
                    created.volume = 0f
                    created.repeatMode = Player.REPEAT_MODE_ALL
                    created.addListener(object : Player.Listener {
                        override fun onVideoSizeChanged(videoSize: androidx.media3.common.VideoSize) {
                            binding.mpBgVideoView.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                            binding.mpBgVideoView.requestLayout()
                            scheduleLetterboxCropCheck(350L)
                        }
                        override fun onRenderedFirstFrame() {
                            revealRenderedBgVideo()
                            scheduleLetterboxCropCheck(280L)
                        }
                        override fun onPlaybackStateChanged(playbackState: Int) {
                            if (playbackState == Player.STATE_READY) {
                                val targetPos = if (pendingBgResumeMs >= 0L) {
                                    pendingBgResumeMs.also { pendingBgResumeMs = -1L }
                                } else {
                                    MusicPlayerController.state.value.positionMs
                                }
                                val vDur = created.duration
                                if (targetPos > 1500L && (vDur <= 0L || targetPos + 1500L < vDur) &&
                                    kotlin.math.abs(created.currentPosition - targetPos) > 1800L
                                ) {
                                    created.seekTo(targetPos)
                                }
                                if (!bgVideoFrameRendered && (bgVideoPlayer?.videoSize?.width ?: 0) > 0) {
                                    revealRenderedBgVideo()
                                }
                                scheduleLetterboxCropCheck(1000L)
                                scheduleLetterboxCropCheck(2400L)
                            }
                        }
                        override fun onPlayerError(error: PlaybackException) {
                            android.util.Log.e("DotMeloVideo", "bgVideoPlayer onPlayerError: ${error.errorCodeName} ${error.message}", error)
                            val resumeAt = maxOf(
                                bgVideoPlayer?.currentPosition ?: 0L,
                                MusicPlayerController.state.value.positionMs
                            ).coerceAtLeast(0L)
                            val failedUrl = activeBgVideoUrl
                            if (failedUrl.isNotBlank()) triedBgUrls.add(failedUrl)
                            val curSt = MusicPlayerController.state.value
                            val nextOpt = curSt.videoOptions.firstOrNull { it.videoUrl !in triedBgUrls }
                            if (nextOpt != null && curSt.currentTrack?.id == activeBgTrackId && !isDestroyed) {
                                pendingBgResumeMs = resumeAt
                                activeBgVideoUrl = ""
                                updateBgVideoState(activeBgTrackId, curSt.videoOptions)
                            } else if (curSt.currentTrack?.id == activeBgTrackId && bgReResolveTrackId != activeBgTrackId && !isDestroyed) {
                                bgReResolveTrackId = activeBgTrackId
                                pendingBgResumeMs = resumeAt
                                triedBgUrls.clear()
                                activeBgVideoUrl = ""
                                MusicPlayerController.ensureVideoOptions(this@MusicPlayerActivity, forceRefresh = true)
                            } else {
                                stopBgVideo()
                                applyArtworkStageVisibility()
                                applyDynamicThemeBackground()
                                refreshBgVideoButtonAppearance(resources.displayMetrics.density, curSt)
                            }
                        }
                    })
                    bgVideoPlayer = created
                }
        }
        binding.mpBgVideoView.player = bp
        bp.setMediaItem(YouTubeNewPipeSource.buildVideoMediaItem(pick.videoUrl))
        bp.prepare()
        bp.playWhenReady = isPlayingNow
    }

    private fun stopBgVideo() {
        videoHandler.removeCallbacks(letterboxScanRunnable)
        bgVideoFrameRendered = false
        detectedLetterboxScale = 1.04f
        binding.mpBgVideoWrap.animate().cancel()
        binding.mpBgVideoView.animate().cancel()
        binding.mpBgVideoView.scaleX = 1.04f
        binding.mpBgVideoView.scaleY = 1.04f
        binding.mpBgVideoView.translationY = 0f
        runCatching {
            bgVideoPlayer?.pause()
            bgVideoPlayer?.clearMediaItems()
        }
        binding.mpBgVideoView.player = null
        binding.mpBgVideoWrap.isVisible = false
        binding.mpBgVideoWrap.alpha = 0f
        activeBgTrackId = ""
        activeBgVideoUrl = ""
    }

    private val triedFullscreenVideoUrls = mutableSetOf<String>()
    private var fullscreenReResolveTrackId: String = ""

    @OptIn(UnstableApi::class)
    private fun startVideoStream(
        options: List<YouTubeNewPipeSource.VideoQualityOption>,
        title: String,
        resumeMs: Long,
        preferred: YouTubeNewPipeSource.VideoQualityOption? = null
    ) {
        if (options.isEmpty()) {
            exitVideoMode(resumeAudio = true)
            return
        }
        val curTrackId = MusicPlayerController.state.value.currentTrack?.id.orEmpty()
        if (activeVideoTrackId != curTrackId) {
            triedFullscreenVideoUrls.clear()
            fullscreenReResolveTrackId = ""
            activeVideoTrackId = curTrackId
        }
        val available = options.filterNot { it.videoUrl in triedFullscreenVideoUrls }.ifEmpty { options }
        val prefHeight = MusicThemeManager.getPreferredVideoQuality(this).toIntOrNull()
        val capHeight = RegionNetworkHelper.getSpeedTier(this).maxVideoHeight
        val chosen = preferred ?: (if (prefHeight != null) {
            available.minByOrNull { kotlin.math.abs(it.height - prefHeight) }
        } else {
            available.filter { it.height <= capHeight }.maxByOrNull { it.height }
                ?: available.maxByOrNull { it.height }
        }) ?: available.first()
        selectedVideoOption = chosen
        triedFullscreenVideoUrls.add(chosen.videoUrl)
        binding.mpVidTitle.text = title
        binding.mpVidQualityBtn.text = chosen.label
        binding.mpVideoSpinner.isVisible = true

        val okFactory = OkHttpDataSource.Factory(NetClient.videoClient)
        val resolving = ResolvingDataSource.Factory(okFactory) { spec ->
            val hdrs = YouTubeNewPipeSource.mediaHeadersForUrl(spec.uri.toString())
            spec.buildUpon().setHttpRequestHeaders(spec.httpRequestHeaders + hdrs).build()
        }
        val chunked = YouTubeChunkedDataSource.Factory(resolving, 2L * 1024L * 1024L)
        val msFactory = DefaultMediaSourceFactory(DefaultDataSource.Factory(this, chunked))
            .setLoadErrorHandlingPolicy(DefaultLoadErrorHandlingPolicy(4))

        val vp = videoPlayer ?: run {
            val trackSelector = DefaultTrackSelector(this).apply {
                setParameters(
                    buildUponParameters()
                        .setMaxVideoSize(1920, 1080)
                        .setMaxVideoBitrate(24_000_000)
                        .setForceHighestSupportedBitrate(true)
                )
            }
            val loadControl = DefaultLoadControl.Builder()
                .setBufferDurationsMs(12_000, 48_000, 300, 800)
                .setPrioritizeTimeOverSizeThresholds(true)
                .build()
            ExoPlayer.Builder(this)
                .setTrackSelector(trackSelector)
                .setMediaSourceFactory(msFactory)
                .setLoadControl(loadControl)
                .build()
                .also { created ->
                    created.addListener(object : Player.Listener {
                        override fun onPlaybackStateChanged(playbackState: Int) {
                            binding.mpVideoSpinner.isVisible = playbackState == Player.STATE_BUFFERING
                            if (playbackState == Player.STATE_ENDED && isVideoMode) {
                                MusicPlayerController.skipNext()
                                MusicPlayerController.pauseForVideoHandoff()
                            }
                        }

                        override fun onPlayerError(error: PlaybackException) {
                            android.util.Log.e("DotMeloVideo", "startVideoStream error: ${error.errorCodeName} ${error.message}", error)
                            val resumeAt = created.currentPosition.coerceAtLeast(0L)
                            val stNow = MusicPlayerController.state.value
                            val alt = stNow.videoOptions.firstOrNull { it.videoUrl !in triedFullscreenVideoUrls && it.isMuxed }
                                ?: stNow.videoOptions.firstOrNull { it.videoUrl !in triedFullscreenVideoUrls }
                            if (alt != null && !isDestroyed) {
                                startVideoStream(stNow.videoOptions, title, resumeAt, alt)
                                return
                            }
                            val trNow = stNow.currentTrack
                            if (trNow != null && fullscreenReResolveTrackId != trNow.id && !isDestroyed) {
                                fullscreenReResolveTrackId = trNow.id
                                triedFullscreenVideoUrls.clear()
                                if (trNow.youtubeUrl.isNotBlank()) YouTubeNewPipeSource.invalidateCache(trNow.youtubeUrl)
                                MusicPlayerController.ensureVideoOptions(this@MusicPlayerActivity, forceRefresh = true)
                                binding.mpVideoSpinner.isVisible = true
                                lifecycleScope.launch {
                                    val fresh = withContext(Dispatchers.IO) {
                                        YouTubeNewPipeSource.resolvePlayableVideoForTrack(trNow.title, trNow.artist, trNow.youtubeUrl, trNow.durationSec)
                                    }
                                    if (!isDestroyed && isVideoMode) {
                                        if (fresh.isNotEmpty()) {
                                            startVideoStream(fresh, trNow.title, resumeAt)
                                        } else {
                                            Toast.makeText(this@MusicPlayerActivity, "Video stream unavailable — returning to audio", Toast.LENGTH_SHORT).show()
                                            exitVideoMode(resumeAudio = true)
                                        }
                                    }
                                }
                                return
                            }
                            Toast.makeText(this@MusicPlayerActivity, "Video stream unavailable — returning to audio", Toast.LENGTH_SHORT).show()
                            exitVideoMode(resumeAudio = true)
                        }
                    })
                    videoPlayer = created
                }
        }
        if (chosen.isMuxed || chosen.audioUrl.isBlank()) {
            vp.setMediaSource(msFactory.createMediaSource(YouTubeNewPipeSource.buildVideoMediaItem(chosen.videoUrl)))
        } else {
            val vSource = msFactory.createMediaSource(YouTubeNewPipeSource.buildVideoMediaItem(chosen.videoUrl))
            val aSource = msFactory.createMediaSource(MediaItem.fromUri(chosen.audioUrl))
            vp.setMediaSource(MergingMediaSource(true, vSource, aSource))
        }
        binding.mpVideoPlayerView.player = vp
        vp.prepare()
        if (resumeMs > 0L) vp.seekTo(resumeMs)
        vp.playWhenReady = true
        videoHandler.removeCallbacks(videoTickRunnable)
        videoHandler.post(videoTickRunnable)
    }

    private fun showVideoQualityDialog() {
        val opts = MusicPlayerController.state.value.videoOptions
        val tr = MusicPlayerController.state.value.currentTrack ?: return
        if (opts.isEmpty()) return
        DotWaveDialogs.showSingleChoiceDialog(
            ctx = this,
            title = "Music Video Quality",
            subtitle = tr.title,
            options = opts.mapIndexed { idx, opt ->
                DotWaveDialogs.ChoiceOption(idx.toString(), opt.label)
            },
            selectedId = ""
        ) { chosen ->
            chosen.id.toIntOrNull()?.let { idx ->
                val picked = opts.getOrNull(idx) ?: return@let
                val pos = videoPlayer?.currentPosition?.coerceAtLeast(0L) ?: 0L
                startVideoStream(opts, tr.title, pos, picked)
            }
        }
    }

    private fun exitVideoMode(resumeAudio: Boolean) {
        if (!isVideoMode) return
        isVideoMode = false
        isVideoFullscreen = false
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        videoHandler.removeCallbacks(hideHudRunnable)
        videoHandler.removeCallbacks(videoTickRunnable)
        val vp = videoPlayer
        val pos = vp?.currentPosition?.coerceAtLeast(0L) ?: MusicPlayerController.state.value.positionMs
        val wasPlaying = vp?.isPlaying ?: true
        runCatching {
            vp?.pause()
            vp?.stop()
            vp?.clearMediaItems()
        }
        binding.mpVideoPlayerView.player = null
        binding.mpVideoOverlay.isVisible = false
        if (resumeAudio) {
            MusicPlayerController.returnFromVideoHandoff(pos, wasPlaying)
        }
    }

    private fun showAddToPlaylistDialog(track: MusicTrack) {
        val pls = MusicLibraryStore.getPlaylists(this)
        val opts = pls.map {
            DotWaveDialogs.ChoiceOption(it.id, it.name, "${it.tracks.size} songs")
        } + DotWaveDialogs.ChoiceOption("__new__", "+ Create New Playlist", "Start a fresh playlist")
        DotWaveDialogs.showSingleChoiceDialog(
            ctx = this,
            title = "Add to Playlist",
            subtitle = track.title,
            options = opts,
            selectedId = ""
        ) { chosen ->
            if (chosen.id == "__new__") {
                DotWaveDialogs.showTextInputDialog(
                    ctx = this,
                    title = "New Playlist",
                    hint = "Playlist name",
                    positiveLabel = "Create"
                ) { name ->
                    MusicLibraryStore.createPlaylist(this, name, track)
                    Toast.makeText(this, "Added to '$name'", Toast.LENGTH_SHORT).show()
                }
            } else {
                MusicLibraryStore.addTrackToPlaylist(this, chosen.id, track)
                Toast.makeText(this, "Added to '${chosen.title}'", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private val dynamicSleepTicker = object : Runnable {
        override fun run() {
            if (isDestroyed) return
            val remMs = MusicPlayerController.sleepTimerRemainingMs()
            val st = MusicPlayerController.state.value
            if (remMs > 0L && st.errorMessage == null && !st.isBuffering) {
                val sec = (remMs / 1000L).toInt()
                binding.mpStatusMid.isVisible = true
                binding.mpStatusMid.text = String.format("⏱ %02d:%02d • Sleep Timer", sec / 60, sec % 60)
            } else if (remMs <= 0L && binding.mpStatusMid.text.toString().contains("Sleep Timer")) {
                binding.mpStatusMid.isVisible = false
                binding.mpStatusMid.text = ""
            }
            videoHandler.postDelayed(this, 1000L)
        }
    }

    override fun onResume() {
        super.onResume()
        syncVolumeSliderFromSystem()
        MusicPlayerController.ensureVideoOptions(this)
        val st = MusicPlayerController.state.value
        updateBgVideoState(st.currentTrack?.id.orEmpty(), st.videoOptions)
        videoHandler.removeCallbacks(dynamicSleepTicker)
        videoHandler.post(dynamicSleepTicker)
    }

    override fun onPause() {
        super.onPause()
        videoHandler.removeCallbacks(dynamicSleepTicker)
        if (!isInPictureInPictureMode) {
            runCatching { bgVideoPlayer?.pause() }
        }
    }

    override fun onDestroy() {
        videoHandler.removeCallbacksAndMessages(null)
        glowAnimator?.cancel()
        float3dAnimator?.cancel()
        runCatching { bgVideoPlayer?.release() }
        bgVideoPlayer = null
        runCatching { videoPlayer?.release() }
        videoPlayer = null
        vinylAnimator?.cancel()
        playBtnSpinAnimator?.cancel()
        super.onDestroy()
    }
}
