package com.dotmelo.music.music

import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.GestureDetector
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.progressindicator.LinearProgressIndicator
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.appcompat.app.AppCompatActivity
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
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
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import coil.load
import com.dotmelo.music.R
import com.dotmelo.music.download.OfflineDownloadManager
import com.dotmelo.music.utils.NetClient
import com.dotmelo.music.utils.RegionNetworkHelper
import com.dotmelo.music.utils.ShimmerSkeletonView
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.card.MaterialCardView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Full-screen Vertical Music Flow / Video Reel screen (Echo Music Flow pattern).
 * Swipes vertically across tracks; auto-renders portrait-cropped HD Music Video behind controls
 * once loaded while falling back smoothly to dynamic blurred artwork + synced lyrics.
 */
@OptIn(UnstableApi::class)
class MusicFlowActivity : AppCompatActivity() {

    private lateinit var pager: ViewPager2
    private lateinit var topOverlay: LinearLayout
    private lateinit var backBtn: ImageButton
    private lateinit var flowTitlePill: TextView
    private lateinit var muteTopBtn: ImageButton
    private lateinit var currentTheme: MusicTheme

    private var tracks: MutableList<MusicTrack> = mutableListOf()
    private var videoEnabled: Boolean = true
    private var fullFrameMode: Boolean = false
    private var autoCamFollow: Boolean = true
    private var isMuted: Boolean = false
    private var prevRepeatMode: MusicRepeatMode = MusicRepeatMode.OFF
    private var prevSpeed: Float = 1.0f
    private var lastVideoWidth: Int = 0
    private var lastVideoHeight: Int = 0
    private var currentSubjectPanX: Float = 0f
    private var prevPanLuma: IntArray? = null
    private var pendingSeekSyncedTrackId: String = ""
    private var pendingResumeVideoPosMs: Long = -1L
    private var reResolveVideoTrackId: String = ""
    private var showLyricsOverlay: Boolean = true
    private var activeVideoTrackId: String = ""
    private var activeReelVideoUrl: String = ""
    private var activeQualityHeight: Int = 0
    private var requestedVideoTrackId: String = ""
    private val triedVideoUrls = mutableSetOf<String>()
    private var currentReelScale: Float = 1.0f
    private var videoFrameRendered: Boolean = false
    private val flowHandler = Handler(Looper.getMainLooper())
    private val letterboxScanRunnable = Runnable { detectAndCropBakedLetterbox() }
    private val smartPanRunnable = object : Runnable {
        override fun run() {
            updateSmartSubjectPan()
            if (!isFinishing && !isDestroyed && videoEnabled && autoCamFollow && !fullFrameMode) {
                flowHandler.postDelayed(this, 240L)
            }
        }
    }
    private var reelVideoPlayer: ExoPlayer? = null
    private var sharedVideoView: PlayerView? = null
    private var activePageHolder: FlowVH? = null
    private var activeLyricsTrackId: String = ""
    private var lyricsLoadingTrackId: String = ""
    private var activeLyricsData: LyricsData = LyricsData()
    private var activePlainLyricLines: List<String> = emptyList()
    private var lastShownLyricText: String = ""
    private var lastObservedTrackId: String = ""
    private var lastObservedPlaying: Boolean? = null
    private var lastObservedVideoCount: Int = -1
    private var lastObservedVideoSearching: Boolean? = null
    private var lastObservedVideoEnabled: Boolean? = null
    private lateinit var adapter: FlowPagerAdapter

    companion object {
        fun launch(context: Context, tracks: List<MusicTrack>, startIndex: Int = 0) {
            if (tracks.isNotEmpty() && MusicPlayerController.state.value.currentTrack == null) {
                MusicPlayerController.playQueue(context, tracks, startIndex)
            }
            val intent = Intent(context, MusicFlowActivity::class.java)
            context.startActivity(intent)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        MusicPlayerController.init(this)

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
        WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars = false

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val dp = resources.displayMetrics.density
        val rawTheme = MusicThemeManager.current(this)
        val theme = if (rawTheme.isLight) MusicThemeManager.themes.first() else rawTheme
        currentTheme = theme
        WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightNavigationBars = false

        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            keepScreenOn = true
        }

        pager = ViewPager2(this).apply {
            orientation = ViewPager2.ORIENTATION_VERTICAL
            offscreenPageLimit = 1
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            setPageTransformer { page, position ->
                val absPos = kotlin.math.abs(position).coerceIn(0f, 1f)
                page.alpha = 1f - absPos * 0.28f
                val s = 1f - absPos * 0.055f
                page.scaleX = s
                page.scaleY = s
            }
        }
        root.addView(pager)

        // Minimal Uncluttered Instagram-Style Top Bar (Back · Reels · Quick Mute toggle only; controls live in right rail & sheet)
        isMuted = MusicThemeManager.isReelsMuted(this)
        prevRepeatMode = MusicPlayerController.state.value.repeatMode
        prevSpeed = MusicPlayerController.state.value.playbackSpeed
        applyReelsPlaybackPrefs()

        topOverlay = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((14 * dp).toInt(), (10 * dp).toInt(), (14 * dp).toInt(), (8 * dp).toInt())
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP
            )
        }
        backBtn = ImageButton(this).apply {
            setImageResource(R.drawable.ic_p_back)
            imageTintList = ColorStateList.valueOf(Color.WHITE)
            background = when {
                theme.isNothingMono -> DotBorderDrawable(Color.parseColor("#88000000"), Color.parseColor("#D71921"), 20f, dp, 1.5f, 3.2f)
                theme.isGlass -> LiquidGlassDrawable(theme.copy(isLight = false), 20f, dp, highlighted = false)
                else -> MusicThemeManager.pillDrawable(Color.parseColor("#66000000"), Color.parseColor("#33FFFFFF"), 20f, dp)
            }
            setPadding((10 * dp).toInt(), (10 * dp).toInt(), (10 * dp).toInt(), (10 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams((42 * dp).toInt(), (42 * dp).toInt())
            setOnClickListener {
                MusicHaptics.tick(it)
                finish()
            }
        }
        flowTitlePill = TextView(this).apply {
            text = "DotPulse"
            setTextColor(Color.WHITE)
            textSize = 18.5f
            typeface = if (theme.isNothingMono) Typeface.MONOSPACE else Typeface.DEFAULT_BOLD
            setTypeface(typeface, Typeface.BOLD)
            setShadowLayer(6f, 0f, 2f, Color.BLACK)
            maxLines = 1
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = (12 * dp).toInt() }
        }
        muteTopBtn = ImageButton(this).apply {
            setImageResource(if (videoEnabled) R.drawable.ic_video_cam else R.drawable.ic_music)
            contentDescription = "Toggle Video or Artwork"
            imageTintList = ColorStateList.valueOf(Color.WHITE)
            background = when {
                theme.isNothingMono -> DotBorderDrawable(Color.parseColor("#88000000"), Color.parseColor("#D71921"), 20f, dp, 1.5f, 3.2f)
                theme.isGlass -> LiquidGlassDrawable(theme.copy(isLight = false), 20f, dp, highlighted = false)
                else -> MusicThemeManager.pillDrawable(Color.parseColor("#66000000"), Color.parseColor("#33FFFFFF"), 20f, dp)
            }
            setPadding((9 * dp).toInt(), (9 * dp).toInt(), (9 * dp).toInt(), (9 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams((40 * dp).toInt(), (40 * dp).toInt())
            setOnClickListener {
                MusicHaptics.confirm(it)
                animateTapBounce(it)
                videoEnabled = !videoEnabled
                val st = MusicPlayerController.state.value
                if (videoEnabled) {
                    triedVideoUrls.clear()
                    activeVideoTrackId = ""
                    val tr = st.currentTrack
                    if (tr != null) {
                        MusicPlayerController.ensureVideoOptions(this@MusicFlowActivity, forceRefresh = false)
                        syncVideoForCurrentTrack(tr.id, st.videoOptions, st.isPlaying)
                    }
                    Toast.makeText(this@MusicFlowActivity, "Video Mode", Toast.LENGTH_SHORT).show()
                } else {
                    stopReelVideo()
                    Toast.makeText(this@MusicFlowActivity, "Artwork Mode", Toast.LENGTH_SHORT).show()
                }
                updateTopModeUi(st)
            }
        }
        topOverlay.addView(backBtn)
        topOverlay.addView(flowTitlePill)
        topOverlay.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) })
        topOverlay.addView(muteTopBtn)
        root.addView(topOverlay)
        updateTopModeUi(MusicPlayerController.state.value)

        ViewCompat.setOnApplyWindowInsetsListener(topOverlay) { v, insets ->
            val top = insets.getInsets(WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.displayCutout()).top
            v.setPadding((14 * dp).toInt(), top + (8 * dp).toInt(), (14 * dp).toInt(), (8 * dp).toInt())
            insets
        }

        setContentView(root)

        val initialSt = MusicPlayerController.state.value
        val curQ = initialSt.queue
        tracks = if (curQ.isNotEmpty()) {
            curQ.toMutableList()
        } else {
            MusicPlayerController.getRecentTracks(this).toMutableList()
        }
        adapter = FlowPagerAdapter(dp, theme)
        pager.adapter = adapter
        if (tracks.isEmpty()) {
            lifecycleScope.launch {
                val seed = withContext(Dispatchers.IO) { MusicRepository.fetchHomeFeed().trendingTracks }
                if (seed.isNotEmpty() && !isFinishing) {
                    tracks = seed.toMutableList()
                    MusicPlayerController.playQueue(this@MusicFlowActivity, tracks, 0)
                    adapter.notifyDataSetChanged()
                }
            }
        } else if (initialSt.currentIndex in tracks.indices) {
            pager.setCurrentItem(initialSt.currentIndex, false)
        }
        pager.post {
            if (!isFinishing && !isDestroyed) {
                MusicPlayerController.state.value.currentTrack?.let { tr ->
                    bindActivePageForTrack(pager.currentItem, tr)
                }
                if (videoEnabled && tracks.size > 1) {
                    MusicPlayerController.prewarmAdjacentVideos(this, tracks, pager.currentItem)
                }
            }
        }

        pager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageScrollStateChanged(state: Int) {
                if (state == ViewPager2.SCROLL_STATE_DRAGGING) {
                    runCatching { reelVideoPlayer?.pause() }
                } else if (state == ViewPager2.SCROLL_STATE_IDLE && videoEnabled && MusicPlayerController.state.value.isPlaying) {
                    runCatching { reelVideoPlayer?.play() }
                }
            }

            override fun onPageSelected(position: Int) {
                val tr = tracks.getOrNull(position) ?: return
                val cur = MusicPlayerController.state.value.currentTrack
                if (cur?.id != tr.id) {
                    stopReelVideo()
                    requestedVideoTrackId = ""
                    MusicPlayerController.playQueue(this@MusicFlowActivity, tracks, position)
                }
                if (videoEnabled && tr.id != requestedVideoTrackId) {
                    requestedVideoTrackId = tr.id
                    MusicPlayerController.ensureVideoOptions(this@MusicFlowActivity)
                }
                if (videoEnabled && tracks.size > 1) {
                    MusicPlayerController.prewarmAdjacentVideos(this@MusicFlowActivity, tracks, position)
                }
                bindActivePageForTrack(position, tr)
            }
        })

        observePlayerState()
    }

    private fun observePlayerState() {
        lifecycleScope.launch {
            MusicPlayerController.state.collectLatest { st ->
                val tr = st.currentTrack ?: return@collectLatest
                val trackChanged = tr.id != lastObservedTrackId
                val playChanged = st.isPlaying != lastObservedPlaying
                val videoChanged = st.videoOptions.size != lastObservedVideoCount ||
                    st.isVideoSearching != lastObservedVideoSearching ||
                    videoEnabled != lastObservedVideoEnabled

                if (st.queue.isNotEmpty() && st.queue.size != tracks.size) {
                    tracks = st.queue.toMutableList()
                    adapter.notifyDataSetChanged()
                }
                if (st.currentIndex in tracks.indices && pager.currentItem != st.currentIndex) {
                    pager.setCurrentItem(st.currentIndex, true)
                }
                if (trackChanged || playChanged || videoChanged) {
                    lastObservedTrackId = tr.id
                    lastObservedPlaying = st.isPlaying
                    lastObservedVideoCount = st.videoOptions.size
                    lastObservedVideoSearching = st.isVideoSearching
                    lastObservedVideoEnabled = videoEnabled

                    if (st.isPlaying || videoEnabled) {
                        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    } else {
                        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    }
                    if (videoEnabled && st.videoOptions.isEmpty() && !st.isVideoSearching && tr.id != requestedVideoTrackId) {
                        requestedVideoTrackId = tr.id
                        MusicPlayerController.ensureVideoOptions(this@MusicFlowActivity)
                    }
                    bindActivePageForTrack(pager.currentItem, tr)
                    syncVideoForCurrentTrack(tr.id, st.videoOptions, st.isPlaying)
                    updateTopModeUi(st)
                    loadLyricsIfNeeded(tr)
                }
                activePageHolder?.updatePlaybackUi(st, activeLyricsData)
            }
        }
    }

    private fun bindActivePageForTrack(position: Int, tr: MusicTrack) {
        val rv = pager.getChildAt(0) as? RecyclerView ?: return
        val holder = rv.findViewHolderForAdapterPosition(position) as? FlowVH
        if (holder == null) {
            pager.post {
                if (!isFinishing && !isDestroyed && pager.currentItem == position) {
                    val h2 = (pager.getChildAt(0) as? RecyclerView)?.findViewHolderForAdapterPosition(position) as? FlowVH
                    if (h2 != null) {
                        activePageHolder = h2
                        if (videoEnabled && reelVideoPlayer != null && activeVideoTrackId == tr.id) {
                            attachVideoViewToHolder(h2)
                        }
                        h2.updatePlaybackUi(MusicPlayerController.state.value, activeLyricsData)
                    }
                }
            }
            return
        }
        if (activePageHolder !== holder) {
            activePageHolder = holder
            if (videoEnabled && reelVideoPlayer != null && activeVideoTrackId == tr.id) {
                attachVideoViewToHolder(holder)
            }
        } else if (videoEnabled && reelVideoPlayer != null && activeVideoTrackId == tr.id &&
            (sharedVideoView?.parent !== holder.videoSlot || sharedVideoView?.player !== reelVideoPlayer)
        ) {
            attachVideoViewToHolder(holder)
        }
        activePageHolder?.updatePlaybackUi(MusicPlayerController.state.value, activeLyricsData)
    }

    private fun applyScaleModeToVideoView() {
        val pv = sharedVideoView ?: return
        val isPortraitSource = lastVideoHeight > lastVideoWidth && lastVideoHeight > 0
        if (fullFrameMode && !isPortraitSource) {
            pv.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
            currentReelScale = 1.0f
            pv.animate().cancel()
            pv.scaleX = 1.0f
            pv.scaleY = 1.0f
            pv.translationY = 0f
            (pv.videoSurfaceView as? TextureView)?.let { tv ->
                tv.translationX = 0f
            }
            currentSubjectPanX = 0f
        } else {
            pv.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM
            currentReelScale = 1.0f
            pv.scaleX = currentReelScale
            pv.scaleY = currentReelScale
            if (!autoCamFollow || isPortraitSource) {
                (pv.videoSurfaceView as? TextureView)?.let { tv ->
                    tv.translationX = 0f
                }
                currentSubjectPanX = 0f
            }
        }
        pv.requestLayout()
    }

    private fun attachVideoViewToHolder(holder: FlowVH) {
        val pv = sharedVideoView ?: (LayoutInflater.from(this)
            .inflate(R.layout.view_flow_texture_player, holder.videoSlot, false) as PlayerView).apply {
            sharedVideoView = this
        }
        applyScaleModeToVideoView()
        if (pv.parent !== holder.videoSlot) {
            (pv.parent as? ViewGroup)?.removeView(pv)
            holder.videoSlot.addView(pv)
        }
        if (pv.player !== reelVideoPlayer) {
            pv.player = reelVideoPlayer
        }
        if (videoFrameRendered) {
            holder.videoSlot.visibility = View.VISIBLE
            holder.videoSlot.alpha = 1f
            holder.artCard.isVisible = false
            holder.artGlow.isVisible = false
            holder.haloRing.isVisible = false
        } else {
            // Keep VISIBLE at 0.01f so Android attaches SurfaceTexture and triggers onRenderedFirstFrame()
            holder.videoSlot.visibility = View.VISIBLE
            holder.videoSlot.alpha = 0.01f
            holder.artCard.isVisible = true
            holder.artGlow.isVisible = true
            holder.haloRing.isVisible = true
        }
    }

    private fun syncVideoForCurrentTrack(
        trackId: String,
        options: List<YouTubeNewPipeSource.VideoQualityOption>,
        isPlaying: Boolean
    ) {
        if (!videoEnabled || options.isEmpty() || trackId.isBlank()) {
            stopReelVideo()
            return
        }
        if (activeVideoTrackId == trackId && reelVideoPlayer != null) {
            reelVideoPlayer?.playWhenReady = isPlaying
            activePageHolder?.let { h ->
                if (sharedVideoView?.parent !== h.videoSlot || sharedVideoView?.player !== reelVideoPlayer) {
                    attachVideoViewToHolder(h)
                }
            }
            return
        }
        if (activeVideoTrackId != trackId) {
            triedVideoUrls.clear()
            pendingSeekSyncedTrackId = ""
            pendingResumeVideoPosMs = -1L
            reResolveVideoTrackId = ""
            lastVideoWidth = 0
            lastVideoHeight = 0
        }
        val available = options.filterNot { it.videoUrl in triedVideoUrls }.ifEmpty { options }
        val prefHeight = MusicThemeManager.getPreferredVideoQuality(this).toIntOrNull()
        val capHeight = RegionNetworkHelper.getSpeedTier(this).maxVideoHeight
        val isSlowNet = capHeight <= 480 || MusicThemeManager.isDataSaverEnabled(this)
        val pick = (if (prefHeight != null) {
            available.minByOrNull { kotlin.math.abs(it.height - prefHeight) }
        } else if (isSlowNet) {
            // Fast start on lower quality muxed stream first to avoid stalls/buffering
            available
                .sortedWith(
                    compareByDescending<YouTubeNewPipeSource.VideoQualityOption> { it.isMuxed }
                        .thenBy { it.height.coerceAtLeast(240) }
                )
                .firstOrNull()
        } else {
            // Prefer muxed HLS / 480p-720p fast starter then auto-upgrade cleanly
            val capped = available.filter { it.height <= capHeight }.ifEmpty { available }
            capped
                .sortedWith(
                    compareByDescending<YouTubeNewPipeSource.VideoQualityOption> { it.isMuxed }
                        .thenByDescending { it.height.coerceAtMost(720) }
                        .thenByDescending { it.height }
                )
                .firstOrNull()
        }) ?: available.firstOrNull() ?: return

        activeVideoTrackId = trackId
        activeReelVideoUrl = pick.videoUrl
        activeQualityHeight = pick.height
        videoFrameRendered = false
        currentReelScale = 1.04f
        sharedVideoView?.let {
            it.animate().cancel()
            it.scaleX = currentReelScale
            it.scaleY = currentReelScale
            it.translationY = 0f
        }
        activePageHolder?.let {
            it.videoSlot.visibility = View.VISIBLE
            it.videoSlot.alpha = 0.01f
            it.artCard.isVisible = true
            it.artCard.alpha = 1f
            it.artCard.scaleX = 1f
            it.artCard.scaleY = 1f
            it.artGlow.isVisible = true
            it.haloRing.isVisible = true
        }
        val rp = reelVideoPlayer ?: run {
            val okFactory = OkHttpDataSource.Factory(NetClient.videoClient)
            val resolving = ResolvingDataSource.Factory(okFactory) { spec ->
                val hdrs = YouTubeNewPipeSource.mediaHeadersForUrl(spec.uri.toString())
                spec.buildUpon().setHttpRequestHeaders(spec.httpRequestHeaders + hdrs).build()
            }
            val chunked = YouTubeChunkedDataSource.Factory(resolving, 2L * 1024L * 1024L)
            val msFactory = DefaultMediaSourceFactory(DefaultDataSource.Factory(this, chunked))
                .setLoadErrorHandlingPolicy(DefaultLoadErrorHandlingPolicy(3))
            val selector = DefaultTrackSelector(this).apply {
                setParameters(
                    buildUponParameters()
                        .setMaxVideoSize(1920, 1080)
                        .setMaxVideoBitrate(24_000_000)
                        .setForceHighestSupportedBitrate(true)
                )
            }
            val loadControl = DefaultLoadControl.Builder()
                .setBufferDurationsMs(14_000, 42_000, 350, 950)
                .setPrioritizeTimeOverSizeThresholds(true)
                .build()
            ExoPlayer.Builder(this)
                .setTrackSelector(selector)
                .setMediaSourceFactory(msFactory)
                .setLoadControl(loadControl)
                .build()
                .also { created ->
                    created.volume = 0f
                    created.repeatMode = Player.REPEAT_MODE_ALL
                    created.addListener(object : Player.Listener {
                        override fun onVideoSizeChanged(videoSize: androidx.media3.common.VideoSize) {
                            lastVideoWidth = videoSize.width
                            lastVideoHeight = videoSize.height
                            applyScaleModeToVideoView()
                            if (!fullFrameMode) scheduleLetterboxCropCheck(340L)
                        }
                        override fun onPlaybackStateChanged(playbackState: Int) {
                            if (playbackState == Player.STATE_READY && pendingSeekSyncedTrackId != activeVideoTrackId) {
                                pendingSeekSyncedTrackId = activeVideoTrackId
                                val audioPos = if (pendingResumeVideoPosMs >= 0L) {
                                    pendingResumeVideoPosMs.also { pendingResumeVideoPosMs = -1L }
                                } else {
                                    MusicPlayerController.state.value.positionMs
                                }
                                val vDur = created.duration
                                if (audioPos > 1500L && (vDur <= 0L || audioPos + 1500L < vDur)) {
                                    created.seekTo(audioPos)
                                }
                            }
                        }
                        override fun onRenderedFirstFrame() {
                            videoFrameRendered = true
                            activePageHolder?.let { h ->
                                h.shimmerOverlay.animate().alpha(0f).setDuration(200L).withEndAction {
                                    h.shimmerOverlay.isVisible = false
                                    h.shimmerOverlay.alpha = 1f
                                }.start()
                                h.loadingPill.isVisible = false
                                attachVideoViewToHolder(h)
                                h.videoSlot.animate().cancel()
                                h.videoSlot.visibility = View.VISIBLE
                                h.videoSlot.alpha = 0f
                                h.videoSlot.animate().alpha(1f).setDuration(240L).setInterpolator(DecelerateInterpolator()).start()
                                h.artCard.animate().cancel()
                                h.artCard.animate()
                                    .alpha(0f)
                                    .scaleX(0.96f)
                                    .scaleY(0.96f)
                                    .setDuration(200L)
                                    .setInterpolator(DecelerateInterpolator())
                                    .withEndAction {
                                        h.artCard.isVisible = false
                                        h.artCard.alpha = 1f
                                        h.artCard.scaleX = 1f
                                        h.artCard.scaleY = 1f
                                    }
                                    .start()
                                h.artGlow.isVisible = false
                                h.haloRing.isVisible = false
                            }
                            // Adaptive upgrade: if started on <=480p and higher HD exists, upgrade seamlessly once playing smoothly
                            val curStUp = MusicPlayerController.state.value
                            val manualPref = MusicThemeManager.getPreferredVideoQuality(this@MusicFlowActivity).toIntOrNull()
                            if (manualPref == null && activeQualityHeight in 1..480 && !MusicThemeManager.isDataSaverEnabled(this@MusicFlowActivity)) {
                                val hdOpt = curStUp.videoOptions
                                    .filter { it.height >= 720 && it.videoUrl !in triedVideoUrls }
                                    .maxByOrNull { it.height }
                                val targetTid = activeVideoTrackId
                                if (hdOpt != null && targetTid.isNotBlank()) {
                                    flowHandler.postDelayed({
                                        if (!isFinishing && videoEnabled && activeVideoTrackId == targetTid &&
                                            (reelVideoPlayer?.playbackState == Player.STATE_READY) &&
                                            activeQualityHeight in 1..480
                                        ) {
                                            pendingResumeVideoPosMs = maxOf(
                                                reelVideoPlayer?.currentPosition ?: 0L,
                                                MusicPlayerController.state.value.positionMs
                                            )
                                            pendingSeekSyncedTrackId = ""
                                            triedVideoUrls.add(activeReelVideoUrl)
                                            activeVideoTrackId = ""
                                            syncVideoForCurrentTrack(targetTid, listOf(hdOpt), MusicPlayerController.state.value.isPlaying)
                                        }
                                    }, 2600L)
                                }
                            }
                            updateTopModeUi(curStUp)
                            prevPanLuma = null
                            currentSubjectPanX = 0f
                            if (!fullFrameMode) {
                                scheduleLetterboxCropCheck(280L)
                                scheduleLetterboxCropCheck(1000L)
                                flowHandler.removeCallbacks(smartPanRunnable)
                                if (autoCamFollow) {
                                    flowHandler.postDelayed(smartPanRunnable, 360L)
                                }
                            }
                        }
                        override fun onPlayerError(error: PlaybackException) {
                            val resumePos = maxOf(
                                reelVideoPlayer?.currentPosition ?: 0L,
                                MusicPlayerController.state.value.positionMs
                            ).coerceAtLeast(0L)
                            if (activeReelVideoUrl.isNotBlank()) triedVideoUrls.add(activeReelVideoUrl)
                            val curSt = MusicPlayerController.state.value
                            val nextOpt = curSt.videoOptions.filterNot { it.videoUrl in triedVideoUrls }.maxByOrNull { it.height }
                            if (nextOpt != null && curSt.currentTrack?.id == activeVideoTrackId && !isFinishing) {
                                pendingResumeVideoPosMs = resumePos
                                pendingSeekSyncedTrackId = ""
                                activeVideoTrackId = ""
                                syncVideoForCurrentTrack(curSt.currentTrack?.id.orEmpty(), curSt.videoOptions, curSt.isPlaying)
                            } else if (curSt.currentTrack?.id == activeVideoTrackId && reResolveVideoTrackId != activeVideoTrackId && !isFinishing) {
                                reResolveVideoTrackId = activeVideoTrackId
                                pendingResumeVideoPosMs = resumePos
                                triedVideoUrls.clear()
                                activeVideoTrackId = ""
                                MusicPlayerController.ensureVideoOptions(this@MusicFlowActivity, forceRefresh = true)
                                updateTopModeUi(curSt)
                            } else {
                                stopReelVideo()
                                updateTopModeUi(curSt)
                            }
                        }
                    })
                    reelVideoPlayer = created
                }
        }
        activePageHolder?.let {
            attachVideoViewToHolder(it)
            it.shimmerOverlay.isVisible = true
            it.shimmerOverlay.alpha = 1f
            it.loadingPill.isVisible = true
            it.loadingPill.text = "✦ Loading ${pick.height}p Video..."
        }
        val rpSpeed = MusicThemeManager.getReelsSpeed(this)
        rp.setPlaybackSpeed(rpSpeed)
        rp.setMediaItem(YouTubeNewPipeSource.buildVideoMediaItem(pick.videoUrl))
        rp.prepare()
        rp.playWhenReady = isPlaying
        updateTopModeUi(MusicPlayerController.state.value)
    }

    private fun toggleMute() {
        isMuted = !isMuted
        MusicThemeManager.setReelsMuted(this, isMuted)
        MusicPlayerController.setAudioMuted(isMuted)
        updateTopModeUi(MusicPlayerController.state.value)
    }

    private fun applyReelsPlaybackPrefs() {
        val autoNext = MusicThemeManager.isReelsAutoplayNext(this)
        val loopCur = MusicThemeManager.isReelsLoopEnabled(this)
        MusicPlayerController.setRepeatMode(
            when {
                autoNext -> MusicRepeatMode.ALL
                loopCur -> MusicRepeatMode.ONE
                else -> MusicRepeatMode.OFF
            }
        )
        val spd = MusicThemeManager.getReelsSpeed(this)
        MusicPlayerController.setPlaybackSpeed(spd)
        MusicPlayerController.setAudioMuted(isMuted)
        runCatching { reelVideoPlayer?.setPlaybackSpeed(spd) }
    }

    private fun stopReelVideo() {
        flowHandler.removeCallbacks(letterboxScanRunnable)
        flowHandler.removeCallbacks(smartPanRunnable)
        prevPanLuma = null
        currentSubjectPanX = 0f
        (sharedVideoView?.videoSurfaceView as? TextureView)?.let { tv ->
            tv.animate().cancel()
            tv.translationX = 0f
        }
        val wasActive = activeVideoTrackId.isNotEmpty() || videoFrameRendered || sharedVideoView?.player != null
        videoFrameRendered = false
        activeVideoTrackId = ""
        activeReelVideoUrl = ""
        activeQualityHeight = 0
        currentReelScale = 1.0f
        if (wasActive) {
            runCatching {
                reelVideoPlayer?.pause()
                reelVideoPlayer?.clearMediaItems()
            }
            sharedVideoView?.player = null
        }
        activePageHolder?.let { h ->
            h.videoSlot.animate().cancel()
            h.videoSlot.isVisible = false
            h.videoSlot.alpha = 0f
            h.artGlow.isVisible = true
            h.haloRing.isVisible = true
            if (wasActive && !h.artCard.isVisible) {
                h.artCard.animate().cancel()
                h.artCard.isVisible = true
                h.artCard.alpha = 0f
                h.artCard.scaleX = 0.95f
                h.artCard.scaleY = 0.95f
                h.artCard.animate()
                    .alpha(1f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(220L)
                    .setInterpolator(DecelerateInterpolator())
                    .start()
            } else if (!h.artCard.isVisible) {
                h.artCard.isVisible = true
                h.artCard.alpha = 1f
                h.artCard.scaleX = 1f
                h.artCard.scaleY = 1f
            }
        }
        updateTopModeUi(MusicPlayerController.state.value)
    }

    private fun updateTopModeUi(st: MusicPlaybackState) {
        if (!::muteTopBtn.isInitialized) return
        muteTopBtn.setImageResource(if (videoEnabled) R.drawable.ic_video_cam else R.drawable.ic_music)
        val isAutoNext = MusicThemeManager.isReelsAutoplayNext(this)
        flowTitlePill.text = when {
            !videoEnabled -> "DotPulse • Art"
            activeQualityHeight > 0 && isAutoNext -> "DotPulse • ${activeQualityHeight}p"
            isAutoNext -> "DotPulse • Auto-Next"
            else -> "DotPulse"
        }
    }

    private fun showReelsSettingsSheet(track: MusicTrack) {
        val st = MusicPlayerController.state.value
        val dp = resources.displayMetrics.density
        val dialog = BottomSheetDialog(this)
        val rootSheet = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val r = 24f * dp
            background = when {
                currentTheme.isNothingMono -> DotGridCardDrawable(Color.parseColor("#0D0D11"), currentTheme.strokeColor, Color.WHITE, 24f, dp)
                currentTheme.isGlass -> LiquidGlassDrawable(currentTheme.copy(isLight = false), 26f, dp, highlighted = false)
                else -> GradientDrawable().apply {
                    setColor(Color.parseColor("#F20A0C12"))
                    cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
                    setStroke((1 * dp).toInt().coerceAtLeast(1), Color.parseColor("#33FFFFFF"))
                }
            }
            setPadding((20 * dp).toInt(), (14 * dp).toInt(), (20 * dp).toInt(), (24 * dp).toInt())
        }
        rootSheet.addView(View(this).apply {
            background = MusicThemeManager.pillDrawable(Color.parseColor("#4DFFFFFF"), Color.TRANSPARENT, 3f, dp)
            layoutParams = LinearLayout.LayoutParams((42 * dp).toInt(), (4 * dp).toInt()).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = (14 * dp).toInt()
            }
        })
        rootSheet.addView(TextView(this).apply {
            text = "DotPulse Options"
            setTextColor(Color.WHITE)
            textSize = 18.5f
            setTypeface(null, Typeface.BOLD)
        })
        rootSheet.addView(TextView(this).apply {
            text = "${track.title} • ${track.artist}"
            setTextColor(Color.parseColor("#94A3B8"))
            textSize = 12f
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(0, (2 * dp).toInt(), 0, (14 * dp).toInt())
        })

        val maxScrollH = (resources.displayMetrics.heightPixels * 0.58f).toInt()
        val scroll = androidx.core.widget.NestedScrollView(this).apply {
            isNestedScrollingEnabled = true
            isVerticalScrollBarEnabled = true
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, maxScrollH)
        }
        val listCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(listCol)
        rootSheet.addView(scroll)

        fun addSheetOption(iconRes: Int, title: String, value: String, active: Boolean = false, danger: Boolean = false, onClick: () -> Unit) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = (50 * dp).toInt()
                background = MusicThemeManager.pillDrawable(
                    if (active) ColorUtils.setAlphaComponent(currentTheme.accentColor, 48) else Color.parseColor("#18FFFFFF"),
                    if (active) currentTheme.accentColor else Color.parseColor("#24FFFFFF"),
                    14f,
                    dp
                )
                setPadding((14 * dp).toInt(), (10 * dp).toInt(), (14 * dp).toInt(), (10 * dp).toInt())
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = (8 * dp).toInt()
                }
                setOnClickListener {
                    MusicHaptics.confirm(it)
                    dialog.dismiss()
                    onClick()
                }
            }
            val icCol = when {
                danger -> Color.parseColor("#EF4444")
                active -> currentTheme.accentColor
                else -> Color.WHITE
            }
            row.addView(ImageView(this).apply {
                setImageResource(iconRes)
                imageTintList = ColorStateList.valueOf(icCol)
                layoutParams = LinearLayout.LayoutParams((22 * dp).toInt(), (22 * dp).toInt()).apply { marginEnd = (12 * dp).toInt() }
            })
            row.addView(TextView(this).apply {
                text = title
                textSize = 14f
                setTypeface(null, Typeface.BOLD)
                setTextColor(if (danger) Color.parseColor("#EF4444") else Color.WHITE)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            if (value.isNotBlank()) {
                row.addView(TextView(this).apply {
                    text = value
                    textSize = 12f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(if (active) currentTheme.accentColor else Color.parseColor("#CBD5E1"))
                })
            }
            listCol.addView(row)
        }

        val shareLink = if (track.youtubeUrl.isNotBlank()) track.youtubeUrl else "https://adityasaini404.github.io/DotMelo/"
        addSheetOption(R.drawable.ic_share, "Share Reel", "Options ›") {
            DotWaveDialogs.showInstagramShareSheet(this, track.title, track.artist, shareLink, track)
        }
        addSheetOption(R.drawable.ic_link, "Copy Link", "Copy") {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            cm.setPrimaryClip(android.content.ClipData.newPlainText("DotMelo Reel", shareLink))
            Toast.makeText(this, "Link copied!", Toast.LENGTH_SHORT).show()
        }
        val curQ = MusicThemeManager.getPreferredVideoQuality(this)
        addSheetOption(R.drawable.ic_video_cam, "Playback Quality", if (activeQualityHeight > 0) "${activeQualityHeight}p (${curQ})" else curQ.uppercase()) {
            showQualityBottomSheet()
        }
        val curSpd = MusicThemeManager.getReelsSpeed(this)
        addSheetOption(R.drawable.ic_speed, "Playback Speed", "${curSpd}x") {
            showReelsSpeedSheet()
        }
        addSheetOption(
            if (isMuted) R.drawable.ic_volume_off else R.drawable.ic_volume_up,
            if (isMuted) "Unmute Audio" else "Mute Audio",
            if (isMuted) "Muted" else "Sound On",
            active = isMuted
        ) {
            toggleMute()
        }
        val autoNext = MusicThemeManager.isReelsAutoplayNext(this)
        addSheetOption(R.drawable.ic_play_arrow_solid, "Auto-Play Next Reel", if (autoNext) "ON" else "OFF", active = autoNext) {
            MusicThemeManager.setReelsAutoplayNext(this, !autoNext)
            applyReelsPlaybackPrefs()
            updateTopModeUi(st)
        }
        val loopOn = MusicThemeManager.isReelsLoopEnabled(this)
        addSheetOption(R.drawable.ic_loop, "Loop Current Reel", if (loopOn) "ON" else "OFF", active = loopOn) {
            MusicThemeManager.setReelsLoopEnabled(this, !loopOn)
            applyReelsPlaybackPrefs()
        }
        val frameLabel = when {
            fullFrameMode -> "Fit All"
            autoCamFollow -> "Auto Cam"
            else -> "Center Crop"
        }
        addSheetOption(R.drawable.ic_p_rotate, "Video Framing", frameLabel) {
            when {
                !fullFrameMode && autoCamFollow -> autoCamFollow = false
                !fullFrameMode && !autoCamFollow -> fullFrameMode = true
                else -> { fullFrameMode = false; autoCamFollow = true }
            }
            applyScaleModeToVideoView()
        }
        addSheetOption(R.drawable.ic_music, if (videoEnabled) "Switch to Art Backdrop" else "Enable Video Reel", if (videoEnabled) "Video On" else "Art Only", active = videoEnabled) {
            videoEnabled = !videoEnabled
            if (videoEnabled) {
                triedVideoUrls.clear()
                activeVideoTrackId = ""
                MusicPlayerController.ensureVideoOptions(this, forceRefresh = true)
                syncVideoForCurrentTrack(track.id, MusicPlayerController.state.value.videoOptions, MusicPlayerController.state.value.isPlaying)
            } else {
                stopReelVideo()
            }
        }
        addSheetOption(R.drawable.ic_lyrics, "Synced Lyrics Overlay", if (showLyricsOverlay) "Visible" else "Hidden", active = showLyricsOverlay) {
            showLyricsOverlay = !showLyricsOverlay
            activePageHolder?.updatePlaybackUi(MusicPlayerController.state.value, activeLyricsData)
        }
        addSheetOption(R.drawable.ic_nexplay_music, "Open Full Music Player", "Stage ›") {
            stopReelVideo()
            startActivity(Intent(this, MusicPlayerActivity::class.java))
        }
        addSheetOption(R.drawable.ic_p_pip, "Fullscreen Landscape Video", "HD Player ›") {
            val intent = MusicVideoLauncher.buildIntent(this, track, st.videoOptions, st.positionMs, allowOnDemandResolve = true)
            if (intent != null) {
                stopReelVideo()
                startActivity(intent)
            }
        }
        addSheetOption(R.drawable.ic_report, "Report Content / Broken Video", "", danger = true) {
            showReportReelDialog(track)
        }

        dialog.setContentView(rootSheet)
        dialog.setOnShowListener {
            dialog.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)?.let { sheet ->
                sheet.setBackgroundColor(Color.TRANSPARENT)
                runCatching {
                    val beh = com.google.android.material.bottomsheet.BottomSheetBehavior.from(sheet)
                    beh.skipCollapsed = true
                    beh.state = com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
                }
            }
        }
        dialog.show()
    }

    private fun showReelsSpeedSheet() {
        val dp = resources.displayMetrics.density
        val dialog = BottomSheetDialog(this)
        val rootSheet = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val r = 24f * dp
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#EB09090B"))
                cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
                setStroke((1 * dp).toInt().coerceAtLeast(1), Color.parseColor("#33FFFFFF"))
            }
            setPadding((20 * dp).toInt(), (16 * dp).toInt(), (20 * dp).toInt(), (24 * dp).toInt())
        }
        rootSheet.addView(TextView(this).apply {
            text = "Playback Speed"
            setTextColor(Color.WHITE)
            textSize = 18f
            setTypeface(null, Typeface.BOLD)
            setPadding(0, 0, 0, (12 * dp).toInt())
        })
        val curSpd = MusicThemeManager.getReelsSpeed(this)
        listOf(0.75f to "0.75x (Slowed)", 1.0f to "1.0x (Normal)", 1.25f to "1.25x (Crisp)", 1.5f to "1.5x (Fast)", 2.0f to "2.0x (Double)").forEach { (spd, lbl) ->
            val sel = kotlin.math.abs(curSpd - spd) < 0.05f
            rootSheet.addView(TextView(this).apply {
                text = if (sel) "$lbl ✓" else lbl
                textSize = 14.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(if (sel) MusicThemeManager.ctaTextColor(currentTheme) else Color.WHITE)
                background = if (sel) MusicThemeManager.ctaDrawable(currentTheme, 14f, dp)
                else MusicThemeManager.pillDrawable(Color.parseColor("#24FFFFFF"), Color.parseColor("#33FFFFFF"), 14f, dp)
                setPadding((16 * dp).toInt(), (12 * dp).toInt(), (16 * dp).toInt(), (12 * dp).toInt())
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = (8 * dp).toInt()
                }
                setOnClickListener {
                    MusicHaptics.confirm(it)
                    MusicThemeManager.setReelsSpeed(this@MusicFlowActivity, spd)
                    applyReelsPlaybackPrefs()
                    dialog.dismiss()
                }
            })
        }
        dialog.setContentView(rootSheet)
        dialog.setOnShowListener {
            dialog.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)?.let { sheet ->
                sheet.setBackgroundColor(Color.TRANSPARENT)
                runCatching {
                    val beh = com.google.android.material.bottomsheet.BottomSheetBehavior.from(sheet)
                    beh.skipCollapsed = true
                    beh.state = com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
                }
            }
        }
        dialog.show()
    }

    private fun showReelsCommentsSheet(track: MusicTrack) {
        val dp = resources.displayMetrics.density
        val dialog = BottomSheetDialog(this)
        val rootSheet = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val r = 24f * dp
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#F20A0C12"))
                cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
                setStroke((1 * dp).toInt().coerceAtLeast(1), Color.parseColor("#33FFFFFF"))
            }
            setPadding((20 * dp).toInt(), (16 * dp).toInt(), (20 * dp).toInt(), (20 * dp).toInt())
        }
        val partySt = PartyRoomManager.roomState.value
        rootSheet.addView(TextView(this).apply {
            text = if (partySt.active) "Party #${partySt.roomCode} Comments" else "Synced Lyrics & Notes"
            setTextColor(Color.WHITE)
            textSize = 18f
            setTypeface(null, Typeface.BOLD)
        })
        rootSheet.addView(TextView(this).apply {
            text = "${track.title} • ${track.artist}"
            setTextColor(Color.parseColor("#94A3B8"))
            textSize = 12f
            setPadding(0, (2 * dp).toInt(), 0, (12 * dp).toInt())
        })
        val scroll = android.widget.ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, (260 * dp).toInt()).apply {
                bottomMargin = (10 * dp).toInt()
            }
        }
        val listCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        if (partySt.active) {
            val msgs = partySt.reactions.filter { it.kind == "chat" }.take(25).asReversed()
            if (msgs.isEmpty()) {
                listCol.addView(TextView(this).apply {
                    text = "No room comments yet. Start the conversation below!"
                    setTextColor(Color.parseColor("#94A3B8"))
                    textSize = 13f
                })
            } else {
                msgs.forEach { ev ->
                    listCol.addView(TextView(this).apply {
                        text = "${ev.sender}: ${ev.text}"
                        setTextColor(Color.WHITE)
                        textSize = 13.5f
                        setPadding((10 * dp).toInt(), (7 * dp).toInt(), (10 * dp).toInt(), (7 * dp).toInt())
                        background = MusicThemeManager.pillDrawable(Color.parseColor("#18FFFFFF"), Color.parseColor("#24FFFFFF"), 12f, dp)
                        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                            bottomMargin = (6 * dp).toInt()
                        }
                    })
                }
            }
        } else {
            val lines = activeLyricsData.syncedLines.map { it.text }.ifEmpty { activePlainLyricLines }
            if (lines.isEmpty()) {
                listCol.addView(TextView(this).apply {
                    text = "Join a Listening Party to chat live on Reels, or enjoy synced lyrics when available."
                    setTextColor(Color.parseColor("#94A3B8"))
                    textSize = 13f
                })
            } else {
                lines.forEach { ln ->
                    listCol.addView(TextView(this).apply {
                        text = ln
                        setTextColor(Color.parseColor("#E2E8F0"))
                        textSize = 13.5f
                        setPadding(0, (4 * dp).toInt(), 0, (4 * dp).toInt())
                    })
                }
            }
        }
        scroll.addView(listCol)
        rootSheet.addView(scroll)

        if (partySt.active) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            val et = android.widget.EditText(this).apply {
                hint = "Add comment to Party #${partySt.roomCode}..."
                setTextColor(Color.WHITE)
                setHintTextColor(Color.parseColor("#94A3B8"))
                background = MusicThemeManager.pillDrawable(Color.parseColor("#24FFFFFF"), Color.parseColor("#38FFFFFF"), 18f, dp)
                setPadding((14 * dp).toInt(), (10 * dp).toInt(), (14 * dp).toInt(), (10 * dp).toInt())
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = (8 * dp).toInt() }
            }
            row.addView(et)
            row.addView(TextView(this).apply {
                text = "Send"
                textSize = 13f
                setTypeface(null, Typeface.BOLD)
                setTextColor(MusicThemeManager.ctaTextColor(currentTheme))
                background = MusicThemeManager.ctaDrawable(currentTheme, 18f, dp)
                setPadding((14 * dp).toInt(), (10 * dp).toInt(), (14 * dp).toInt(), (10 * dp).toInt())
                setOnClickListener {
                    val txt = et.text?.toString().orEmpty().trim()
                    if (txt.isNotBlank()) {
                        MusicHaptics.confirm(it)
                        PartyRoomManager.sendReaction(txt)
                        dialog.dismiss()
                        Toast.makeText(this@MusicFlowActivity, "Sent to Party!", Toast.LENGTH_SHORT).show()
                    }
                }
            })
            rootSheet.addView(row)
        } else {
            rootSheet.addView(TextView(this).apply {
                text = "Open Listening Party Studio"
                gravity = Gravity.CENTER
                textSize = 13.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(MusicThemeManager.ctaTextColor(currentTheme))
                background = MusicThemeManager.ctaDrawable(currentTheme, 14f, dp)
                setPadding(0, (11 * dp).toInt(), 0, (11 * dp).toInt())
                setOnClickListener {
                    MusicHaptics.confirm(it)
                    dialog.dismiss()
                    PartyActivity.launch(this@MusicFlowActivity)
                }
            })
        }
        dialog.setContentView(rootSheet)
        dialog.setOnShowListener {
            dialog.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)?.let { sheet ->
                sheet.setBackgroundColor(Color.TRANSPARENT)
                runCatching {
                    val beh = com.google.android.material.bottomsheet.BottomSheetBehavior.from(sheet)
                    beh.skipCollapsed = true
                    beh.state = com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
                }
            }
        }
        dialog.show()
    }

    private fun showReelsSaveSheet(track: MusicTrack) {
        val dp = resources.displayMetrics.density
        val dialog = BottomSheetDialog(this)
        val rootSheet = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val r = 24f * dp
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#EB09090B"))
                cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
                setStroke((1 * dp).toInt().coerceAtLeast(1), Color.parseColor("#33FFFFFF"))
            }
            setPadding((20 * dp).toInt(), (16 * dp).toInt(), (20 * dp).toInt(), (24 * dp).toInt())
        }
        rootSheet.addView(TextView(this).apply {
            text = "Save Track"
            setTextColor(Color.WHITE)
            textSize = 18f
            setTypeface(null, Typeface.BOLD)
            setPadding(0, 0, 0, (12 * dp).toInt())
        })
        fun addSaveBtn(label: String, onClick: () -> Unit) {
            rootSheet.addView(TextView(this).apply {
                text = label
                textSize = 14f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.WHITE)
                background = MusicThemeManager.pillDrawable(Color.parseColor("#24FFFFFF"), Color.parseColor("#33FFFFFF"), 14f, dp)
                setPadding((16 * dp).toInt(), (13 * dp).toInt(), (16 * dp).toInt(), (13 * dp).toInt())
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = (8 * dp).toInt()
                }
                setOnClickListener { MusicHaptics.confirm(it); dialog.dismiss(); onClick() }
            })
        }
        val likedNow = MusicPlayerController.isLiked(track.id)
        addSaveBtn(if (likedNow) "Remove from Liked Songs" else "Save to Liked Songs") {
            MusicPlayerController.toggleLike(this, track)
            Toast.makeText(this, if (likedNow) "Removed from Liked" else "Saved to Liked Songs!", Toast.LENGTH_SHORT).show()
        }
        addSaveBtn("Add to a Playlist") {
            val pls = MusicLibraryStore.getPlaylists(this)
            val opts = pls.map { DotWaveDialogs.ChoiceOption(it.id, it.name, "${it.tracks.size} songs") } +
                DotWaveDialogs.ChoiceOption("__new__", "+ New Playlist", "Create playlist")
            DotWaveDialogs.showSingleChoiceDialog(this, "Save to Playlist", track.title, opts, "") { ch ->
                if (ch.id == "__new__") {
                    DotWaveDialogs.showTextInputDialog(this, "New Playlist", "Create a playlist", "Enter playlist name") { pname ->
                        val created = MusicLibraryStore.createPlaylist(this, pname)
                        MusicLibraryStore.addTrackToPlaylist(this, created.id, track)
                        Toast.makeText(this, "Added to ${created.name}", Toast.LENGTH_SHORT).show()
                    }
                } else {
                    MusicLibraryStore.addTrackToPlaylist(this, ch.id, track)
                    Toast.makeText(this, "Added to ${ch.title}", Toast.LENGTH_SHORT).show()
                }
            }
        }
        addSaveBtn("Download for Offline Playback") {
            val target = track.downloadTargetUrl()
            if (target.isBlank() || track.localUri.isNotBlank()) {
                Toast.makeText(this, "Already offline or unavailable", Toast.LENGTH_SHORT).show()
            } else {
                OfflineDownloadManager.enqueueDownload(this, track.title, track.artist, track.imageUrl, target, "", emptyList(), isShort = false, isAudio = true)
                Toast.makeText(this, "Downloading ${track.title}", Toast.LENGTH_SHORT).show()
            }
        }
        dialog.setContentView(rootSheet)
        dialog.setOnShowListener {
            dialog.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)?.let { sheet ->
                sheet.setBackgroundColor(Color.TRANSPARENT)
                runCatching {
                    val beh = com.google.android.material.bottomsheet.BottomSheetBehavior.from(sheet)
                    beh.skipCollapsed = true
                    beh.state = com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
                }
            }
        }
        dialog.show()
    }

    private fun showReportReelDialog(track: MusicTrack) {
        DotWaveDialogs.showSingleChoiceDialog(
            ctx = this,
            title = "Report Content",
            subtitle = track.title,
            options = listOf(
                DotWaveDialogs.ChoiceOption("broken", "Video not playing / Broken stream", "Invalidates cached stream & re-fetches source"),
                DotWaveDialogs.ChoiceOption("mismatch", "Wrong music video matched", "Switches back to clean audio backdrop"),
                DotWaveDialogs.ChoiceOption("inappropriate", "Inappropriate or spam content", "Skips to next track")
            ),
            selectedId = ""
        ) { ch ->
            when (ch.id) {
                "broken" -> {
                    if (track.youtubeUrl.isNotBlank()) YouTubeNewPipeSource.invalidateCache(track.youtubeUrl)
                    triedVideoUrls.clear()
                    activeVideoTrackId = ""
                    MusicPlayerController.ensureVideoOptions(this, forceRefresh = true)
                    Toast.makeText(this, "Reported & refreshing video source...", Toast.LENGTH_SHORT).show()
                }
                "mismatch" -> {
                    videoEnabled = false
                    stopReelVideo()
                    Toast.makeText(this, "Switched back to Art backdrop", Toast.LENGTH_SHORT).show()
                }
                else -> {
                    val next = (pager.currentItem + 1).coerceAtMost((tracks.size - 1).coerceAtLeast(0))
                    if (next != pager.currentItem) pager.setCurrentItem(next, true)
                    Toast.makeText(this, "Feedback recorded", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun showQualityBottomSheet() {
        val st = MusicPlayerController.state.value
        val tr = st.currentTrack ?: return
        val opts = st.videoOptions.distinctBy { it.height }.sortedByDescending { it.height }
        if (opts.isEmpty()) {
            MusicPlayerController.ensureVideoOptions(this)
            Toast.makeText(this, "Fetching video qualities...", Toast.LENGTH_SHORT).show()
            return
        }
        val dp = resources.displayMetrics.density
        val dialog = BottomSheetDialog(this)
        val rootSheet = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val r = 24f * dp
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#EB09090B"))
                cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
                setStroke((1 * dp).toInt().coerceAtLeast(1), Color.parseColor("#33FFFFFF"))
            }
            setPadding((20 * dp).toInt(), (16 * dp).toInt(), (20 * dp).toInt(), (24 * dp).toInt())
        }
        rootSheet.addView(TextView(this).apply {
            text = "Reel Video Quality"
            setTextColor(Color.WHITE)
            textSize = 18f
            setTypeface(null, Typeface.BOLD)
            setPadding(0, 0, 0, (12 * dp).toInt())
        })
        val curPref = MusicThemeManager.getPreferredVideoQuality(this)
        val choices: List<Pair<String, String>> = listOf("auto" to "Auto (Best HD)") +
            opts.map { it.height.toString() to "${it.height}p HD" }

        for ((key, label) in choices) {
            val isSelected = curPref == key || (key != "auto" && key.toIntOrNull() == activeQualityHeight && curPref != "auto")
            rootSheet.addView(TextView(this).apply {
                text = if (isSelected) "$label ✓" else label
                textSize = 14.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(if (isSelected) MusicThemeManager.ctaTextColor(currentTheme) else Color.WHITE)
                background = if (isSelected) {
                    MusicThemeManager.ctaDrawable(currentTheme, 14f, dp)
                } else {
                    MusicThemeManager.pillDrawable(Color.parseColor("#24FFFFFF"), Color.parseColor("#33FFFFFF"), 14f, dp)
                }
                setPadding((16 * dp).toInt(), (13 * dp).toInt(), (16 * dp).toInt(), (13 * dp).toInt())
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (8 * dp).toInt() }
                setOnClickListener {
                    MusicHaptics.confirm(it)
                    MusicThemeManager.setPreferredVideoQuality(this@MusicFlowActivity, key)
                    videoEnabled = true
                    triedVideoUrls.clear()
                    activeVideoTrackId = ""
                    syncVideoForCurrentTrack(tr.id, st.videoOptions, st.isPlaying)
                    dialog.dismiss()
                }
            })
        }
        dialog.setContentView(rootSheet)
        dialog.setOnShowListener {
            dialog.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)?.let { sheet ->
                sheet.setBackgroundColor(Color.TRANSPARENT)
                runCatching {
                    val beh = com.google.android.material.bottomsheet.BottomSheetBehavior.from(sheet)
                    beh.skipCollapsed = true
                    beh.state = com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
                }
            }
        }
        dialog.show()
    }

    private fun scheduleLetterboxCropCheck(delayMs: Long) {
        flowHandler.postDelayed(letterboxScanRunnable, delayMs)
    }

    private fun updateSmartSubjectPan() {
        if (isFinishing || isDestroyed || !videoEnabled || !autoCamFollow || fullFrameMode) return
        if (lastVideoWidth <= lastVideoHeight || lastVideoWidth <= 0 || lastVideoHeight <= 0) return
        val rp = reelVideoPlayer ?: return
        if (!rp.isPlaying) return
        val pv = sharedVideoView ?: return
        val tv = pv.videoSurfaceView as? TextureView ?: return
        if (pv.width <= 0 || tv.width <= 0) return

        val overflowHalfPx = ((tv.width * pv.scaleX - pv.width) / 2f)
        if (overflowHalfPx < 24f) return

        val w = 48
        val h = 27
        val bmp = runCatching { tv.getBitmap(w, h) }.getOrNull() ?: return
        try {
            val curr = IntArray(w * h)
            val prev = prevPanLuma
            var weightedX = 0.0
            var totalWeight = 0.0
            for (y in 3 until (h - 4)) {
                for (x in 2 until (w - 2)) {
                    val c = bmp.getPixel(x, y)
                    val luma = (Color.red(c) * 30 + Color.green(c) * 59 + Color.blue(c) * 11) / 100
                    curr[y * w + x] = luma
                    val leftLuma = if (x > 2) curr[y * w + (x - 1)] else luma
                    val edge = kotlin.math.abs(luma - leftLuma)
                    val motion = if (prev != null && prev.size == curr.size) kotlin.math.abs(luma - prev[y * w + x]) else 0
                    val weight = (motion * 2.2) + (edge * 0.65)
                    if (weight > 12.0) {
                        val nx = (x.toDouble() / (w - 1).toDouble()) * 2.0 - 1.0
                        weightedX += nx * weight
                        totalWeight += weight
                    }
                }
            }
            prevPanLuma = curr
            if (totalWeight > 280.0) {
                val centroidNorm = (weightedX / totalWeight).toFloat().coerceIn(-0.85f, 0.85f)
                val targetPan = (-centroidNorm * overflowHalfPx * 0.90f).coerceIn(-overflowHalfPx, overflowHalfPx)
                val nextPan = currentSubjectPanX + (targetPan - currentSubjectPanX) * 0.22f
                if (kotlin.math.abs(nextPan - currentSubjectPanX) > 4f) {
                    currentSubjectPanX = nextPan
                    tv.animate().cancel()
                    tv.animate()
                        .translationX(nextPan)
                        .setDuration(230L)
                        .setInterpolator(DecelerateInterpolator())
                        .start()
                }
            }
        } finally {
            bmp.recycle()
        }
    }

    private fun detectAndCropBakedLetterbox() {
        if (isFinishing || isDestroyed || !videoEnabled || reelVideoPlayer == null) return
        val pv = sharedVideoView ?: return
        val tv = pv.videoSurfaceView as? TextureView ?: return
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
                    val targetScale = ((1.03f / activeFraction)).coerceIn(1.06f, 1.54f)
                    val viewH = pv.height.toFloat().coerceAtLeast(1f)
                    val shiftY = ((bottomBars - topBars) / 96f) * viewH * targetScale
                    if (targetScale > currentReelScale + 0.03f) {
                        currentReelScale = targetScale
                        pv.animate()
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

    private fun animateTapBounce(view: View) {
        view.animate().scaleX(0.92f).scaleY(0.92f).setDuration(75L).withEndAction {
            view.animate().scaleX(1f).scaleY(1f).setDuration(140L).setInterpolator(OvershootInterpolator(1.6f)).start()
        }.start()
    }

    private fun loadLyricsIfNeeded(track: MusicTrack, force: Boolean = false) {
        if (!force && activeLyricsTrackId == track.id) return
        activeLyricsTrackId = track.id
        lyricsLoadingTrackId = track.id
        activeLyricsData = LyricsData()
        activePlainLyricLines = emptyList()
        lastShownLyricText = ""
        activePageHolder?.updatePlaybackUi(MusicPlayerController.state.value, activeLyricsData)
        lifecycleScope.launch {
            val lyr = withContext(Dispatchers.IO) { MusicRepository.fetchLyrics(track) }
            if (activeLyricsTrackId == track.id && !isFinishing) {
                lyricsLoadingTrackId = ""
                activeLyricsData = lyr
                activePlainLyricLines = lyr.plainLyrics.lines().map { it.trim() }.filter { it.isNotBlank() }
                activePageHolder?.updatePlaybackUi(MusicPlayerController.state.value, activeLyricsData)
            }
        }
    }

    override fun onPause() {
        super.onPause()
        reelVideoPlayer?.playWhenReady = false
    }

    override fun onResume() {
        super.onResume()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val st = MusicPlayerController.state.value
        if (videoEnabled && st.isPlaying && activeVideoTrackId.isNotBlank()) {
            reelVideoPlayer?.playWhenReady = true
        }
    }

    override fun onDestroy() {
        flowHandler.removeCallbacksAndMessages(null)
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        MusicPlayerController.setAudioMuted(false)
        MusicPlayerController.setRepeatMode(prevRepeatMode)
        MusicPlayerController.setPlaybackSpeed(prevSpeed)
        runCatching { reelVideoPlayer?.release() }
        reelVideoPlayer = null
        sharedVideoView = null
        super.onDestroy()
    }

    inner class FlowPagerAdapter(
        private val dp: Float,
        private val theme: MusicTheme
    ) : RecyclerView.Adapter<FlowVH>() {

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): FlowVH {
            val root = FrameLayout(parent.context).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                setBackgroundColor(Color.BLACK)
            }

            val blurBg = ImageView(parent.context).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    setRenderEffect(RenderEffect.createBlurEffect(64f, 64f, Shader.TileMode.CLAMP))
                } else {
                    alpha = 0.42f
                }
            }
            root.addView(blurBg)

            val videoSlot = FrameLayout(parent.context).apply {
                visibility = View.GONE
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            }
            root.addView(videoSlot)

            val scrim = View(parent.context).apply {
                background = GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(
                        Color.parseColor("#55000000"),
                        Color.TRANSPARENT,
                        Color.TRANSPARENT,
                        Color.parseColor("#D8000000")
                    )
                )
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            }
            root.addView(scrim)

            val artGlow = View(parent.context).apply {
                background = GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    intArrayOf(
                        ColorUtils.setAlphaComponent(theme.accentColor, 145),
                        ColorUtils.setAlphaComponent(theme.accentEndColor, 105)
                    )
                ).apply {
                    shape = GradientDrawable.OVAL
                }
                alpha = 0.55f
                layoutParams = FrameLayout.LayoutParams((336 * dp).toInt(), (336 * dp).toInt(), Gravity.CENTER).apply {
                    bottomMargin = (36 * dp).toInt()
                }
            }
            root.addView(artGlow)

            val haloRing = DotPulseHaloView(parent.context, theme.accentColor, theme.accentEndColor).apply {
                layoutParams = FrameLayout.LayoutParams((348 * dp).toInt(), (348 * dp).toInt(), Gravity.CENTER).apply {
                    bottomMargin = (36 * dp).toInt()
                }
            }
            root.addView(haloRing)

            val artCard = MaterialCardView(parent.context).apply {
                radius = 26f * dp
                cardElevation = 16f * dp
                strokeWidth = (1.2f * dp).toInt().coerceAtLeast(1)
                strokeColor = Color.parseColor("#4DFFFFFF")
                layoutParams = FrameLayout.LayoutParams((292 * dp).toInt(), (292 * dp).toInt(), Gravity.CENTER).apply {
                    bottomMargin = (36 * dp).toInt()
                }
            }
            val artBackdrop = ImageView(parent.context).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                alpha = 0.52f
                visibility = View.GONE
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    setRenderEffect(RenderEffect.createBlurEffect(36f, 36f, Shader.TileMode.CLAMP))
                }
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            }
            val artImg = ImageView(parent.context).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            }
            val artTopHighlight = View(parent.context).apply {
                background = GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(
                        Color.parseColor("#24FFFFFF"),
                        Color.TRANSPARENT,
                        Color.parseColor("#68000000")
                    )
                )
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            }
            val miniEqBadge = LinearLayout(parent.context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = MusicThemeManager.pillDrawable(
                    Color.parseColor("#9E090C14"),
                    ColorUtils.setAlphaComponent(theme.accentColor, 175),
                    12f,
                    dp
                )
                setPadding((9 * dp).toInt(), (4 * dp).toInt(), (9 * dp).toInt(), (4 * dp).toInt())
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM or Gravity.END
                ).apply {
                    setMargins(0, 0, (10 * dp).toInt(), (10 * dp).toInt())
                }
            }
            val miniEqView = DotPulseMiniEqView(parent.context, theme.accentColor).apply {
                layoutParams = LinearLayout.LayoutParams((20 * dp).toInt(), (12 * dp).toInt()).apply {
                    marginEnd = (5 * dp).toInt()
                }
            }
            val miniEqText = TextView(parent.context).apply {
                text = "PULSE"
                textSize = 9.2f
                typeface = Typeface.MONOSPACE
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(Color.WHITE)
                letterSpacing = 0.08f
            }
            miniEqBadge.addView(miniEqView)
            miniEqBadge.addView(miniEqText)

            val shimmerOverlay = ShimmerSkeletonView(parent.context, 24f).apply {
                alpha = 0.45f
                visibility = View.GONE
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            }
            artCard.addView(artBackdrop)
            artCard.addView(artImg)
            artCard.addView(artTopHighlight)
            artCard.addView(miniEqBadge)
            artCard.addView(shimmerOverlay)
            root.addView(artCard)

            val loadingPill = TextView(parent.context).apply {
                text = "✦ Loading HD Video..."
                textSize = 11.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.WHITE)
                background = MusicThemeManager.pillDrawable(
                    Color.parseColor("#B30A0D16"),
                    ColorUtils.setAlphaComponent(theme.accentColor, 185),
                    16f,
                    dp
                )
                setPadding((14 * dp).toInt(), (7 * dp).toInt(), (14 * dp).toInt(), (7 * dp).toInt())
                visibility = View.GONE
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.CENTER
                ).apply { topMargin = (145 * dp).toInt() }
            }
            root.addView(loadingPill)

            val centerPlayGlyph = ImageView(parent.context).apply {
                setImageResource(R.drawable.ic_play_arrow_solid)
                imageTintList = ColorStateList.valueOf(Color.WHITE)
                background = MusicThemeManager.pillDrawable(
                    Color.parseColor("#9E000000"),
                    Color.parseColor("#44FFFFFF"),
                    38f,
                    dp
                )
                setPadding((20 * dp).toInt(), (20 * dp).toInt(), (20 * dp).toInt(), (20 * dp).toInt())
                visibility = View.GONE
                layoutParams = FrameLayout.LayoutParams((76 * dp).toInt(), (76 * dp).toInt(), Gravity.CENTER).apply {
                    bottomMargin = (36 * dp).toInt()
                }
            }
            root.addView(centerPlayGlyph)

            val heartBurst = ImageView(parent.context).apply {
                setImageResource(R.drawable.ic_heart)
                imageTintList = ColorStateList.valueOf(Color.parseColor("#FF2E54"))
                alpha = 0f
                scaleX = 0.2f
                scaleY = 0.2f
                layoutParams = FrameLayout.LayoutParams((86 * dp).toInt(), (86 * dp).toInt(), Gravity.CENTER).apply {
                    bottomMargin = (36 * dp).toInt()
                }
            }
            root.addView(heartBurst)

            // Bottom area: Live Lyric line + Metadata + Action Rail + Slim Progress Bar
            val bottomWrap = LinearLayout(parent.context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding((18 * dp).toInt(), 0, (16 * dp).toInt(), (36 * dp).toInt())
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM
                )
            }
            ViewCompat.setOnApplyWindowInsetsListener(bottomWrap) { v, insets ->
                val bottomNav = insets.getInsets(WindowInsetsCompat.Type.navigationBars() or WindowInsetsCompat.Type.displayCutout()).bottom
                v.setPadding((18 * dp).toInt(), 0, (16 * dp).toInt(), bottomNav + (34 * dp).toInt())
                insets
            }

            val midRow = LinearLayout(parent.context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.BOTTOM
            }

            val metaCol = LinearLayout(parent.context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = (12 * dp).toInt()
                }
            }
            val lyricPrimary = TextView(parent.context).apply {
                setTextColor(Color.WHITE)
                textSize = 19f
                setTypeface(null, Typeface.BOLD)
                maxLines = 2
                visibility = View.GONE
                setShadowLayer(8f, 0f, 2f, Color.BLACK)
            }
            val lyricNext = TextView(parent.context).apply {
                setTextColor(Color.parseColor("#99FFFFFF"))
                textSize = 14f
                setTypeface(null, Typeface.BOLD)
                maxLines = 1
                visibility = View.GONE
                setPadding(0, (2 * dp).toInt(), 0, (12 * dp).toInt())
            }
            val titleTv = TextView(parent.context).apply {
                setTextColor(Color.WHITE)
                textSize = 21f
                setTypeface(null, Typeface.BOLD)
                maxLines = 1
            }
            val artistTv = TextView(parent.context).apply {
                setTextColor(Color.parseColor("#D8E2F0"))
                textSize = 14f
                maxLines = 1
                setPadding(0, (2 * dp).toInt(), 0, (8 * dp).toInt())
            }
            val badgeTv = TextView(parent.context).apply {
                setTextColor(Color.WHITE)
                textSize = 10.5f
                setTypeface(null, Typeface.BOLD)
                setPadding((10 * dp).toInt(), (4 * dp).toInt(), (10 * dp).toInt(), (4 * dp).toInt())
                background = MusicThemeManager.pillDrawable(Color.parseColor("#44090C14"), Color.parseColor("#55FFFFFF"), 14f, dp)
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            }
            metaCol.addView(lyricPrimary)
            metaCol.addView(lyricNext)
            metaCol.addView(titleTv)
            metaCol.addView(artistTv)
            metaCol.addView(badgeTv)

            val railCol = LinearLayout(parent.context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
            }
            fun makeRailBtn(iconRes: Int, labelText: String): Pair<LinearLayout, ImageView> {
                val col = LinearLayout(parent.context).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    setPadding(0, (7 * dp).toInt(), 0, (7 * dp).toInt())
                }
                val btn = ImageView(parent.context).apply {
                    setImageResource(iconRes)
                    imageTintList = ColorStateList.valueOf(Color.WHITE)
                    background = when {
                        theme.isNothingMono -> DotBorderDrawable(Color.parseColor("#77000000"), Color.parseColor("#44FFFFFF"), 23f, dp, 1.4f, 3.0f)
                        theme.isGlass -> LiquidGlassDrawable(theme.copy(isLight = false), 23f, dp, highlighted = false)
                        else -> MusicThemeManager.pillDrawable(Color.parseColor("#5C0A0D16"), Color.parseColor("#38FFFFFF"), 23f, dp)
                    }
                    setPadding((11 * dp).toInt(), (11 * dp).toInt(), (11 * dp).toInt(), (11 * dp).toInt())
                    layoutParams = LinearLayout.LayoutParams((46 * dp).toInt(), (46 * dp).toInt())
                }
                val lbl = TextView(parent.context).apply {
                    text = labelText
                    textSize = 10.5f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(Color.parseColor("#F1F5F9"))
                    setShadowLayer(4f, 0f, 1f, Color.BLACK)
                    setPadding(0, (3 * dp).toInt(), 0, 0)
                }
                col.addView(btn)
                col.addView(lbl)
                return col to btn
            }
            val (likeWrap, likeIcon) = makeRailBtn(R.drawable.ic_heart_outline, "Like")
            val (commentWrap, _) = makeRailBtn(R.drawable.ic_comment, "Comments")
            commentWrap.visibility = View.GONE
            val (shareWrap, _) = makeRailBtn(R.drawable.ic_share, "Share")
            val (saveWrap, _) = makeRailBtn(R.drawable.ic_bookmark, "Save")
            val (moreWrap, _) = makeRailBtn(R.drawable.ic_more_vert, "Options")
            railCol.addView(likeWrap)
            railCol.addView(commentWrap)
            railCol.addView(shareWrap)
            railCol.addView(saveWrap)
            railCol.addView(moreWrap)

            midRow.addView(metaCol)
            midRow.addView(railCol)
            bottomWrap.addView(midRow)

            val progress = MusicThemeManager.createLinearProgress(
                parent.context,
                theme,
                indeterminate = false,
                forceWavy = true
            ).apply {
                max = 1000
                trackColor = Color.parseColor("#44FFFFFF")
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = (14 * dp).toInt() }
            }
            bottomWrap.addView(progress)
            root.addView(bottomWrap)

            return FlowVH(
                root, blurBg, videoSlot, artGlow, haloRing, artCard, artBackdrop, artImg, miniEqView,
                shimmerOverlay, loadingPill, centerPlayGlyph, heartBurst,
                lyricPrimary, lyricNext, titleTv, artistTv, badgeTv,
                likeWrap, likeIcon, commentWrap, shareWrap, saveWrap, moreWrap, progress
            )
        }

        override fun onBindViewHolder(holder: FlowVH, position: Int) {
            val tr = tracks[position]
            holder.bind(tr)
            if (position == pager.currentItem) {
                activePageHolder = holder
                if (videoEnabled && reelVideoPlayer != null && activeVideoTrackId == tr.id) {
                    attachVideoViewToHolder(holder)
                }
                holder.updatePlaybackUi(MusicPlayerController.state.value, activeLyricsData)
            }
        }

        override fun onViewRecycled(holder: FlowVH) {
            holder.clearAnimations()
            super.onViewRecycled(holder)
        }

        override fun getItemCount(): Int = tracks.size
    }

    inner class FlowVH(
        val root: FrameLayout,
        val blurBg: ImageView,
        val videoSlot: FrameLayout,
        val artGlow: View,
        val haloRing: DotPulseHaloView,
        val artCard: MaterialCardView,
        val artBackdrop: ImageView,
        val artImg: ImageView,
        val miniEqView: DotPulseMiniEqView,
        val shimmerOverlay: ShimmerSkeletonView,
        val loadingPill: TextView,
        val centerPlayGlyph: ImageView,
        val heartBurst: ImageView,
        val lyricPrimary: TextView,
        val lyricNext: TextView,
        val titleTv: TextView,
        val artistTv: TextView,
        val badgeTv: TextView,
        val likeWrap: LinearLayout,
        val likeIcon: ImageView,
        val commentWrap: LinearLayout,
        val shareWrap: LinearLayout,
        val saveWrap: LinearLayout,
        val moreWrap: LinearLayout,
        val progress: LinearProgressIndicator
    ) : RecyclerView.ViewHolder(root) {

        private var boundTrack: MusicTrack? = null
        private var glowAnim: AnimatorSet? = null
        private var floatAnim: AnimatorSet? = null
        private var lastArtPlayState: Boolean? = null
        private val hidePulseRunnable = Runnable {
            centerPlayGlyph.animate()
                .alpha(0f)
                .scaleX(0.84f)
                .scaleY(0.84f)
                .setDuration(260L)
                .setInterpolator(DecelerateInterpolator())
                .withEndAction { centerPlayGlyph.visibility = View.GONE }
                .start()
        }

        fun clearAnimations() {
            centerPlayGlyph.removeCallbacks(hidePulseRunnable)
            centerPlayGlyph.animate().cancel()
            centerPlayGlyph.visibility = View.GONE
            glowAnim?.cancel()
            glowAnim = null
            floatAnim?.cancel()
            floatAnim = null
            artCard.translationY = 0f
            artGlow.scaleX = 1f
            artGlow.scaleY = 1f
            haloRing.isPlayingActive = false
            miniEqView.isPlayingActive = false
            lastArtPlayState = null
        }

        private fun updateGlowAndArtScale(playing: Boolean) {
            if (lastArtPlayState == playing) return
            lastArtPlayState = playing
            haloRing.isPlayingActive = playing
            miniEqView.isPlayingActive = playing
            val reduced = MusicThemeManager.isReducedMotion(root.context)
            val s = if (playing) 1.0f else 0.94f
            artCard.animate()
                .scaleX(s)
                .scaleY(s)
                .setDuration(240L)
                .setInterpolator(DecelerateInterpolator())
                .start()
            artGlow.animate()
                .alpha(if (playing) 0.72f else 0.34f)
                .setDuration(280L)
                .start()
            glowAnim?.cancel()
            glowAnim = null
            floatAnim?.cancel()
            floatAnim = null
            if (playing && !reduced) {
                val dpLoc = root.resources.displayMetrics.density
                glowAnim = AnimatorSet().apply {
                    playTogether(
                        ObjectAnimator.ofFloat(artGlow, View.SCALE_X, 0.95f, 1.09f).apply {
                            repeatMode = ObjectAnimator.REVERSE
                            repeatCount = ObjectAnimator.INFINITE
                            duration = 2400L
                        },
                        ObjectAnimator.ofFloat(artGlow, View.SCALE_Y, 0.95f, 1.09f).apply {
                            repeatMode = ObjectAnimator.REVERSE
                            repeatCount = ObjectAnimator.INFINITE
                            duration = 2400L
                        }
                    )
                    start()
                }
                floatAnim = AnimatorSet().apply {
                    playTogether(
                        ObjectAnimator.ofFloat(artCard, View.TRANSLATION_Y, -5.5f * dpLoc, 5.5f * dpLoc).apply {
                            repeatMode = ObjectAnimator.REVERSE
                            repeatCount = ObjectAnimator.INFINITE
                            duration = 3400L
                            interpolator = DecelerateInterpolator(1.2f)
                        }
                    )
                    start()
                }
            } else {
                artCard.animate().translationY(0f).setDuration(240L).start()
                artGlow.animate().scaleX(1f).scaleY(1f).setDuration(240L).start()
            }
        }

        private fun showReelPlayPausePulse(willPlay: Boolean) {
            centerPlayGlyph.removeCallbacks(hidePulseRunnable)
            centerPlayGlyph.setImageResource(
                if (willPlay) R.drawable.ic_play_arrow_solid else R.drawable.ic_pause
            )
            centerPlayGlyph.animate().cancel()
            centerPlayGlyph.visibility = View.VISIBLE
            centerPlayGlyph.alpha = 0f
            centerPlayGlyph.scaleX = 0.78f
            centerPlayGlyph.scaleY = 0.78f
            centerPlayGlyph.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(180L)
                .setInterpolator(DecelerateInterpolator())
                .start()
            centerPlayGlyph.postDelayed(hidePulseRunnable, 720L)
        }

        fun bind(tr: MusicTrack) {
            clearAnimations()
            boundTrack = tr
            titleTv.text = tr.title
            artistTv.text = "${tr.artist} ›"
            artistTv.setOnClickListener {
                MusicHaptics.tick(it)
                ArtistProfileActivity.launchByName(root.context, tr.artist, tr.imageUrl)
            }
            badgeTv.text = tr.displayQualityBadge()
            blurBg.loadHdArtwork(tr.imageUrl, R.drawable.ic_music, currentTheme.accentColor)
            artBackdrop.visibility = View.GONE
            artImg.scaleType = ImageView.ScaleType.CENTER_CROP
            artImg.setPadding(0, 0, 0, 0)
            if (tr.imageUrl.isNotBlank()) {
                artBackdrop.loadHdArtwork(tr.imageUrl, R.drawable.ic_music, currentTheme.accentColor)
                val dpLoc = root.resources.displayMetrics.density
                artImg.imageTintList = null
                artImg.load(tr.imageUrl) {
                    crossfade(true)
                    placeholder(R.drawable.ic_music)
                    error(R.drawable.ic_music)
                    listener(onSuccess = { _, result ->
                        val dw = result.drawable.intrinsicWidth
                        val dh = result.drawable.intrinsicHeight
                        if (dw > 0 && dh > 0 && dw.toFloat() / dh.toFloat() > 1.22f) {
                            artImg.scaleType = ImageView.ScaleType.FIT_CENTER
                            val pad = (6 * dpLoc).toInt()
                            artImg.setPadding(pad, pad, pad, pad)
                            artBackdrop.visibility = View.VISIBLE
                        } else {
                            artImg.scaleType = ImageView.ScaleType.CENTER_CROP
                            artImg.setPadding(0, 0, 0, 0)
                            artBackdrop.visibility = View.GONE
                        }
                    })
                }
            } else {
                artImg.loadHdArtwork("", R.drawable.ic_music, currentTheme.accentColor)
            }
            if (!MusicThemeManager.isReducedMotion(root.context)) {
                artCard.alpha = 0f
                artCard.translationY = 18f * root.resources.displayMetrics.density
                artCard.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setDuration(260L)
                    .setInterpolator(DecelerateInterpolator())
                    .start()
            }
            val showingVideo = videoEnabled && videoFrameRendered && activeVideoTrackId == tr.id
            val loadingVideo = videoEnabled && activeVideoTrackId == tr.id && !showingVideo
            videoSlot.isVisible = showingVideo || loadingVideo
            videoSlot.alpha = when {
                showingVideo -> 1f
                loadingVideo -> 0.01f
                else -> 0f
            }
            shimmerOverlay.isVisible = loadingVideo
            loadingPill.isVisible = loadingVideo
            artCard.isVisible = !showingVideo
            artGlow.isVisible = !showingVideo
            haloRing.isVisible = !showingVideo

            val detector = GestureDetector(root.context, object : GestureDetector.SimpleOnGestureListener() {
                override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                    val willPlay = !MusicPlayerController.state.value.isPlaying
                    MusicHaptics.click(root)
                    MusicPlayerController.togglePlayPause()
                    showReelPlayPausePulse(willPlay)
                    return true
                }
                override fun onDoubleTap(e: MotionEvent): Boolean {
                    if (!MusicPlayerController.isLiked(tr.id)) {
                        MusicPlayerController.toggleLike(root.context, tr)
                    }
                    MusicHaptics.confirm(root)
                    heartBurst.animate().cancel()
                    heartBurst.alpha = 1f
                    heartBurst.scaleX = 0.25f
                    heartBurst.scaleY = 0.25f
                    AnimatorSet().apply {
                        playTogether(
                            ObjectAnimator.ofFloat(heartBurst, View.SCALE_X, 0.25f, 1.18f, 1f),
                            ObjectAnimator.ofFloat(heartBurst, View.SCALE_Y, 0.25f, 1.18f, 1f)
                        )
                        duration = 280L
                        interpolator = OvershootInterpolator()
                        start()
                    }
                    heartBurst.postDelayed({ heartBurst.animate().alpha(0f).setDuration(240L).start() }, 520L)
                    return true
                }
            })
            root.setOnTouchListener { _, ev ->
                detector.onTouchEvent(ev)
                true
            }

            likeWrap.setOnClickListener {
                MusicHaptics.confirm(it)
                animateTapBounce(it)
                MusicSvgAnim.playHeartPulse(likeIcon, !MusicPlayerController.isLiked(tr.id))
                MusicPlayerController.toggleLike(root.context, tr)
            }
            commentWrap.setOnClickListener {
                MusicHaptics.tick(it)
                animateTapBounce(it)
                showReelsCommentsSheet(tr)
            }
            shareWrap.setOnClickListener {
                MusicHaptics.confirm(it)
                animateTapBounce(it)
                val link = if (tr.youtubeUrl.isNotBlank()) tr.youtubeUrl else "https://adityasaini404.github.io/DotMelo/"
                DotWaveDialogs.showInstagramShareSheet(this@MusicFlowActivity, tr.title, tr.artist, link, tr)
            }
            saveWrap.setOnClickListener {
                MusicHaptics.confirm(it)
                animateTapBounce(it)
                showReelsSaveSheet(tr)
            }
            moreWrap.setOnClickListener {
                MusicHaptics.tick(it)
                animateTapBounce(it)
                showReelsSettingsSheet(tr)
            }
        }

        fun updatePlaybackUi(st: MusicPlaybackState, lyr: LyricsData) {
            val tr = boundTrack ?: return
            val isCurrent = st.currentTrack?.id == tr.id
            val liked = st.likedIds.contains(tr.id)
            likeIcon.setImageResource(if (liked) R.drawable.ic_heart else R.drawable.ic_heart_outline)
            likeIcon.imageTintList = ColorStateList.valueOf(
                if (liked) Color.parseColor("#FF2E54") else Color.WHITE
            )

            if (!isCurrent) {
                lyricPrimary.isVisible = false
                lyricNext.isVisible = false
                progress.progress = 0
                return
            }

            if (!videoEnabled || !videoFrameRendered) {
                updateGlowAndArtScale(st.isPlaying)
                val searching = videoEnabled && st.isVideoSearching
                shimmerOverlay.isVisible = searching || (videoEnabled && activeVideoTrackId == tr.id)
                loadingPill.isVisible = shimmerOverlay.isVisible
            } else {
                shimmerOverlay.isVisible = false
                loadingPill.isVisible = false
                // Continuous timestamp sync so full video stays aligned with song even after seek
                reelVideoPlayer?.let { vp ->
                    val vDur = vp.duration
                    if (vDur > 3000L && st.positionMs + 2000L < vDur) {
                        val drift = kotlin.math.abs(vp.currentPosition - st.positionMs)
                        if (drift > 2800L) {
                            vp.seekTo(st.positionMs)
                        }
                    }
                }
            }

            val dur = st.durationMs.coerceAtLeast(1L)
            progress.setProgressCompat(((st.positionMs * 1000L) / dur).toInt().coerceIn(0, 1000), true)

            val synced = lyr.syncedLines
            if (showLyricsOverlay) {
                if (synced.isNotEmpty()) {
                    var idx = 0
                    for (i in synced.indices) {
                        if (st.positionMs + 180L >= synced[i].timeMs) idx = i else break
                    }
                    val curLine = synced[idx].text
                    val nextLine = synced.getOrNull(idx + 1)?.text.orEmpty()
                    lyricPrimary.text = curLine
                    lyricPrimary.isVisible = true
                    lyricNext.text = nextLine
                    lyricNext.isVisible = nextLine.isNotBlank()
                    if (curLine != lastShownLyricText) {
                        lastShownLyricText = curLine
                        lyricPrimary.alpha = 0f
                        lyricPrimary.translationY = 18f
                        lyricPrimary.animate().alpha(1f).translationY(0f).setDuration(220L).start()
                    }
                } else if (activePlainLyricLines.isNotEmpty()) {
                    val pIdx = ((st.positionMs.toDouble() / dur.toDouble()) * activePlainLyricLines.size)
                        .toInt()
                        .coerceIn(0, activePlainLyricLines.lastIndex)
                    val curLine = activePlainLyricLines[pIdx]
                    val nextLine = activePlainLyricLines.getOrNull(pIdx + 1).orEmpty()
                    lyricPrimary.text = curLine
                    lyricPrimary.isVisible = true
                    lyricNext.text = nextLine
                    lyricNext.isVisible = nextLine.isNotBlank()
                    if (curLine != lastShownLyricText) {
                        lastShownLyricText = curLine
                        lyricPrimary.alpha = 0f
                        lyricPrimary.translationY = 14f
                        lyricPrimary.animate().alpha(1f).translationY(0f).setDuration(220L).start()
                    }
                } else if (lyricsLoadingTrackId == tr.id) {
                    lyricPrimary.isVisible = false
                    lyricNext.text = "Fetching lyrics..."
                    lyricNext.isVisible = true
                } else {
                    lyricPrimary.isVisible = false
                    lyricNext.isVisible = false
                }
            } else {
                lyricPrimary.isVisible = false
                lyricNext.isVisible = false
            }
        }
    }
}

class DotPulseHaloView(
    context: Context,
    private val accentColor: Int,
    private val accentEndColor: Int
) : View(context) {

    var isPlayingActive: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                if (value) invalidate()
            }
        }

    private var phase = 0f
    private var lastNs = 0L
    private val dp = resources.displayMetrics.density
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val oval = RectF()

    override fun onDraw(canvas: Canvas) {
        val now = System.nanoTime()
        val dt = if (lastNs == 0L) 0.016f else ((now - lastNs) / 1_000_000_000f).coerceIn(0.004f, 0.05f)
        lastNs = now
        if (isPlayingActive) {
            phase += dt * 1.6f
        }
        val w = width.toFloat()
        val h = height.toFloat()
        val cx = w / 2f
        val cy = h / 2f
        val baseR = (minOf(w, h) / 2f) - 10f * dp
        if (baseR <= 10f) return

        val pulse = 0.5f + 0.5f * sin(phase * 1.9f)
        val outerR = baseR * (0.94f + 0.04f * pulse)
        ringPaint.strokeWidth = 1.6f * dp
        ringPaint.color = ColorUtils.setAlphaComponent(accentColor, if (isPlayingActive) (60 + 55 * pulse).toInt() else 36)
        oval.set(cx - outerR, cy - outerR, cx + outerR, cy + outerR)
        val startDeg = (phase * 28f) % 360f
        canvas.drawArc(oval, startDeg, 105f, false, ringPaint)
        ringPaint.color = ColorUtils.setAlphaComponent(accentEndColor, if (isPlayingActive) (50 + 50 * pulse).toInt() else 28)
        canvas.drawArc(oval, startDeg + 180f, 105f, false, ringPaint)

        // Orbiting dot-matrix constellation around the stage
        val dots = 16
        val dotR = baseR * 0.99f
        for (i in 0 until dots) {
            val angle = (i * (2.0 * PI / dots)) + phase * 0.38
            val dx = cx + (dotR * cos(angle)).toFloat()
            val dy = cy + (dotR * sin(angle)).toFloat()
            val a = if (i % 4 == 0) 205 else 95
            dotPaint.color = ColorUtils.setAlphaComponent(if (i % 2 == 0) accentColor else Color.WHITE, if (isPlayingActive) a else 52)
            canvas.drawCircle(dx, dy, if (i % 4 == 0) 2.6f * dp else 1.5f * dp, dotPaint)
        }

        if (isPlayingActive && isAttachedToWindow) {
            postInvalidateOnAnimation()
        } else {
            lastNs = 0L
        }
    }
}

class DotPulseMiniEqView(
    context: Context,
    private val accentColor: Int
) : View(context) {

    var isPlayingActive: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    private var t = 0f
    private var lastNs = 0L
    private val dp = resources.displayMetrics.density
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
    }

    override fun onDraw(canvas: Canvas) {
        val now = System.nanoTime()
        val dt = if (lastNs == 0L) 0.016f else ((now - lastNs) / 1_000_000_000f).coerceIn(0.004f, 0.05f)
        lastNs = now
        if (isPlayingActive) t += dt * 5.2f

        val w = width.toFloat()
        val h = height.toFloat()
        val bars = 4
        val step = w / bars
        barPaint.strokeWidth = 2.4f * dp
        for (i in 0 until bars) {
            val frac = if (isPlayingActive) {
                (0.28f + 0.68f * ((sin(t + i * 1.35f) + 1f) * 0.5f))
            } else {
                0.24f
            }
            val x = step * i + step * 0.5f
            val barH = (h * frac).coerceAtLeast(2.5f * dp)
            barPaint.color = if (i == 1 || i == 2) Color.WHITE else accentColor
            canvas.drawLine(x, h - 1f * dp, x, h - barH, barPaint)
        }
        if (isPlayingActive && isAttachedToWindow) {
            postInvalidateOnAnimation()
        } else {
            lastNs = 0L
        }
    }
}
