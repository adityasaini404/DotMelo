package com.dotmelo.music.music

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.InputFilter
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import com.google.android.material.loadingindicator.LoadingIndicator
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import coil.load
import com.dotmelo.music.R
import com.google.android.material.card.MaterialCardView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

/**
 * Full-Screen Spacious Listening Party Studio:
 * - Uncluttered top telemetry + Embedded Player with MusicWaveSeekBar & millisecond lock badge
 * - Live Request Alert Banner + Host Auto-Approve ("Open DJ") toggle
 * - WhatsApp / Telegram-inspired Chat Room (avatars, asymmetric tail bubbles, ✓✓ delivery, tap-to-reply,
 *   in-chat interactive Song Suggestion cards, collapsible emoji tray & docked pill composer)
 */
class PartyActivity : AppCompatActivity() {

    private enum class PartyTab { CHAT, PLAYLIST, SEARCH, REQUESTS }

    private lateinit var theme: MusicTheme
    private lateinit var rootLayout: LinearLayout
    private lateinit var headerTitleTv: TextView
    private lateinit var headerSubTv: TextView
    private lateinit var syncBadgeTv: TextView
    private lateinit var bodyHolder: LinearLayout

    // Embedded Live Player Refs
    private var playerArtIv: ImageView? = null
    private var playerTitleTv: TextView? = null
    private var playerArtistTv: TextView? = null
    private var playerBadgeTv: TextView? = null
    private var playerWaveSeek: MusicWaveSeekBar? = null
    private var playerCurTimeTv: TextView? = null
    private var playerTotTimeTv: TextView? = null
    private var hostPlayPauseBtn: TextView? = null
    private var hostShuffleBtn: TextView? = null
    private var hostDjOpenBtn: TextView? = null
    private var guestLikeBtn: TextView? = null
    private var userSeekingBar: Boolean = false

    // Live Audio Bar Refs
    private var audioHostToggleBtn: TextView? = null
    private var audioJoinLeaveBtn: TextView? = null
    private var audioMuteBtn: TextView? = null
    private var audioStatusTv: TextView? = null

    // Live Request Banner (always visible if Host has unreviewed suggestions)
    private var alertBanner: LinearLayout? = null
    private var alertBannerTitle: TextView? = null
    private var alertPlayBtn: TextView? = null
    private var alertQueueBtn: TextView? = null
    private var participantsStrip: LinearLayout? = null

    // Segmented Tab Bar & Panels
    private var activeTab: PartyTab = PartyTab.CHAT
    private val tabPills = mutableMapOf<PartyTab, TextView>()
    private val tabContainers = mutableMapOf<PartyTab, LinearLayout>()
    private var chatFeedBox: LinearLayout? = null
    private var chatScrollView: ScrollView? = null
    private var emojiTray: LinearLayout? = null
    private var replyBanner: LinearLayout? = null
    private var replyBannerTv: TextView? = null
    private var pendingReplyTo: PartyReactionEvent? = null
    private var playlistBox: LinearLayout? = null
    private var pendingBox: LinearLayout? = null
    private var searchResultsBox: LinearLayout? = null
    private var searchProgress: LoadingIndicator? = null

    private var renderedActive: Boolean? = null
    private var renderedPendingSig: String = ""
    private var renderedReactionSig: String = ""
    private var renderedParticipantsSig: String = ""
    private var renderedQueueSig: String = ""
    private var renderedLiveAudioSig: String = ""
    private val timeFmt = SimpleDateFormat("HH:mm", Locale.getDefault())

    private val senderPalette = listOf(
        Color.parseColor("#E11D48"),
        Color.parseColor("#2563EB"),
        Color.parseColor("#059669"),
        Color.parseColor("#9333EA"),
        Color.parseColor("#D97706"),
        Color.parseColor("#0891B2")
    )

    private val micPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            PartyRoomManager.joinLiveAudio(this)
        } else {
            Toast.makeText(this, "Mic permission needed for Live Audio — Text Chat remains active!", Toast.LENGTH_LONG).show()
        }
    }

    companion object {
        fun launch(context: Context) {
            context.startActivity(Intent(context, PartyActivity::class.java))
        }
    }

    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        MusicPlayerController.init(this)
        theme = MusicThemeManager.current(this)

        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = theme.isLight
            isAppearanceLightNavigationBars = theme.isLight
        }

        val dp = resources.displayMetrics.density
        rootLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = MusicThemeManager.screenBackgroundDrawable(theme)
        }

        // Top Bar
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((14 * dp).toInt(), (8 * dp).toInt(), (14 * dp).toInt(), (8 * dp).toInt())
        }
        topBar.addView(ImageButton(this).apply {
            setImageResource(R.drawable.ic_p_back)
            imageTintList = ColorStateList.valueOf(theme.primaryTextColor)
            background = MusicThemeManager.cardDrawable(theme, 18f, dp)
            setPadding((9 * dp).toInt(), (9 * dp).toInt(), (9 * dp).toInt(), (9 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams((36 * dp).toInt(), (36 * dp).toInt()).apply {
                marginEnd = (10 * dp).toInt()
            }
            setOnClickListener {
                MusicHaptics.tick(it)
                finish()
            }
        })
        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        headerTitleTv = TextView(this).apply {
            text = "Listening Party"
            textSize = 17.5f
            typeface = if (theme.isNothingMono) Typeface.MONOSPACE else Typeface.DEFAULT_BOLD
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(theme.primaryTextColor)
        }
        headerSubTv = TextView(this).apply {
            text = "SYNCED AUDIO & CHAT STUDIO"
            textSize = 10f
            letterSpacing = 0.05f
            typeface = if (theme.isNothingMono) Typeface.MONOSPACE else Typeface.DEFAULT
            setTextColor(theme.accentColor)
        }
        titleCol.addView(headerTitleTv)
        titleCol.addView(headerSubTv)
        topBar.addView(titleCol)

        syncBadgeTv = TextView(this).apply {
            text = "MS LOCK"
            textSize = 9.5f
            typeface = Typeface.MONOSPACE
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(theme.accentColor)
            background = MusicThemeManager.pillDrawable(
                ColorUtils.setAlphaComponent(theme.accentColor, 28),
                ColorUtils.setAlphaComponent(theme.accentColor, 140),
                12f,
                dp
            )
            setPadding((9 * dp).toInt(), (4 * dp).toInt(), (9 * dp).toInt(), (4 * dp).toInt())
            visibility = View.GONE
        }
        topBar.addView(syncBadgeTv)
        rootLayout.addView(topBar)

        bodyHolder = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((14 * dp).toInt(), 0, (14 * dp).toInt(), (10 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        rootLayout.addView(bodyHolder)

        ViewCompat.setOnApplyWindowInsetsListener(rootLayout) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            v.setPadding(0, bars.top, 0, bars.bottom)
            insets
        }
        setContentView(rootLayout)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (activeTab != PartyTab.CHAT && PartyRoomManager.roomState.value.active) {
                    selectTab(PartyTab.CHAT)
                    return
                }
                finish()
            }
        })

        renderScreen(PartyRoomManager.roomState.value)
        observeStateFlows()
    }

    private fun observeStateFlows() {
        lifecycleScope.launch {
            PartyRoomManager.roomState.collectLatest { st ->
                if (st.active != renderedActive) {
                    renderScreen(st)
                } else if (st.active) {
                    updateActiveRoomUi(st)
                }
            }
        }
        lifecycleScope.launch {
            MusicPlayerController.state.collectLatest { pb ->
                val st = PartyRoomManager.roomState.value
                if (!st.active) return@collectLatest
                updateEmbeddedPlayerUi(pb, st)
                if (st.isHost) {
                    val qSig = pb.queue.joinToString(",") { it.id } + "|${pb.currentIndex}"
                    if (qSig != renderedQueueSig) {
                        renderedQueueSig = qSig
                        renderSyncedPlaylist(pb.queue, pb.currentIndex, isHost = true)
                    }
                }
            }
        }
    }

    private fun formatTimeMs(ms: Long): String {
        val sec = (ms / 1000L).coerceAtLeast(0L)
        return "${sec / 60L}:${(sec % 60L).toString().padStart(2, '0')}"
    }

    private fun senderColorFor(name: String): Int {
        val idx = abs(name.hashCode()) % senderPalette.size
        return senderPalette[idx]
    }

    private fun bubbleShapeDrawable(
        fillColor: Int,
        strokeColor: Int,
        isMine: Boolean,
        dp: Float
    ): GradientDrawable {
        val rBig = 17f * dp
        val rTail = 4f * dp
        val radii = if (isMine) {
            floatArrayOf(rBig, rBig, rTail, rTail, rBig, rBig, rBig, rBig)
        } else {
            floatArrayOf(rTail, rTail, rBig, rBig, rBig, rBig, rBig, rBig)
        }
        return GradientDrawable().apply {
            setColor(fillColor)
            cornerRadii = radii
            if (strokeColor != Color.TRANSPARENT) {
                setStroke((1f * dp).toInt().coerceAtLeast(1), strokeColor)
            }
        }
    }

    private fun selectTab(tab: PartyTab) {
        val changed = activeTab != tab
        activeTab = tab
        val dp = resources.displayMetrics.density
        val st = PartyRoomManager.roomState.value
        tabPills.forEach { (t, tv) ->
            val on = t == tab
            tv.background = if (on) MusicThemeManager.ctaDrawable(theme, 14f, dp)
            else null
            tv.setTextColor(if (on) MusicThemeManager.ctaTextColor(theme) else theme.mutedTextColor)
            if (t == PartyTab.REQUESTS) tv.isVisible = st.isHost
        }
        tabContainers.forEach { (t, box) ->
            val show = (t == tab) && (t != PartyTab.REQUESTS || st.isHost)
            box.isVisible = show
            if (show && changed && !MusicThemeManager.isReducedMotion(this)) {
                box.alpha = 0f
                box.translationY = 10f * dp
                box.animate().alpha(1f).translationY(0f).setDuration(190L).start()
            }
        }
    }

    private fun renderScreen(st: PartyRoomState) {
        val dp = resources.displayMetrics.density
        renderedActive = st.active
        renderedPendingSig = ""
        renderedReactionSig = ""
        renderedQueueSig = ""
        renderedLiveAudioSig = ""
        pendingReplyTo = null
        tabPills.clear()
        tabContainers.clear()
        bodyHolder.removeAllViews()

        playerArtIv = null
        playerTitleTv = null
        playerArtistTv = null
        playerBadgeTv = null
        playerWaveSeek = null
        playerCurTimeTv = null
        playerTotTimeTv = null
        hostPlayPauseBtn = null
        hostShuffleBtn = null
        hostDjOpenBtn = null
        guestLikeBtn = null
        audioHostToggleBtn = null
        audioJoinLeaveBtn = null
        audioMuteBtn = null
        audioStatusTv = null
        alertBanner = null
        alertBannerTitle = null
        alertPlayBtn = null
        alertQueueBtn = null
        participantsStrip = null
        renderedParticipantsSig = ""
        chatFeedBox = null
        chatScrollView = null
        emojiTray = null
        replyBanner = null
        replyBannerTv = null
        playlistBox = null
        pendingBox = null
        searchResultsBox = null
        searchProgress = null

        val profile = UserVaultManager.ensureInitialized(this)
        val prefs = getSharedPreferences("nexplay_music_prefs", Context.MODE_PRIVATE)
        val savedNick = profile.displayName.ifBlank {
            prefs.getString("party_nickname", "Friend").orEmpty().ifBlank { "Friend" }
        }

        if (!st.active) {
            syncBadgeTv.visibility = View.GONE
            headerTitleTv.text = "Listening Party"
            headerSubTv.text = "MILLISECOND SYNC • WHATSAPP-STYLE CHAT"

            val setupScroll = ScrollView(this).apply {
                isVerticalScrollBarEnabled = false
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
            }
            val setupCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, (6 * dp).toInt(), 0, (16 * dp).toInt())
            }

            // Sleek Studio Live Status Hero Banner
            setupCol.addView(TextView(this).apply {
                text = "● LIVE PARTY STUDIO  •  ZERO-DRIFT SYNC"
                textSize = 10f
                letterSpacing = 0.08f
                typeface = Typeface.MONOSPACE
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(theme.accentColor)
                background = MusicThemeManager.pillDrawable(
                    ColorUtils.setAlphaComponent(theme.accentColor, 26),
                    ColorUtils.setAlphaComponent(theme.accentColor, 130),
                    14f,
                    dp
                )
                setPadding((12 * dp).toInt(), (5 * dp).toInt(), (12 * dp).toInt(), (5 * dp).toInt())
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (12 * dp).toInt() }
            })

            val hostCard = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = when {
                    theme.isNothingMono -> MusicThemeManager.dotCardDrawable(theme, 24f, dp, highlighted = true)
                    theme.isGlass -> LiquidGlassDrawable(theme, 24f, dp, highlighted = true)
                    else -> MusicThemeManager.cardDrawable(theme, 24f, dp, highlighted = true)
                }
                setPadding((18 * dp).toInt(), (18 * dp).toInt(), (18 * dp).toInt(), (18 * dp).toInt())
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (14 * dp).toInt() }
            }
            hostCard.addView(TextView(this).apply {
                text = "Listen Together in Exact Lock"
                textSize = 19.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(theme.primaryTextColor)
            })
            hostCard.addView(TextView(this).apply {
                text = "Host a 4-digit Party room for millisecond-calibrated music sync across DotMelo Android devices, live chat, and instant song suggestions."
                textSize = 12.5f
                setLineSpacing(2f * dp, 1f)
                setTextColor(theme.mutedTextColor)
                setPadding(0, (5 * dp).toInt(), 0, (14 * dp).toInt())
            })
            val nickEt = EditText(this).apply {
                setText(savedNick)
                hint = "Your Display Name"
                maxLines = 1
                textSize = 14f
                setTextColor(theme.primaryTextColor)
                setHintTextColor(theme.mutedTextColor)
                setPadding((14 * dp).toInt(), (12 * dp).toInt(), (14 * dp).toInt(), (12 * dp).toInt())
                background = MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 16f, dp)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (12 * dp).toInt() }
            }
            hostCard.addView(nickEt)
            hostCard.addView(TextView(this).apply {
                text = "✦ Create 4-Digit Party Room"
                gravity = Gravity.CENTER
                textSize = 14.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(MusicThemeManager.ctaTextColor(theme))
                background = MusicThemeManager.ctaDrawable(theme, 18f, dp)
                setPadding((16 * dp).toInt(), (14 * dp).toInt(), (16 * dp).toInt(), (14 * dp).toInt())
                setOnClickListener {
                    MusicHaptics.confirm(it)
                    val res = UserVaultManager.validateGuestName(nickEt.text?.toString().orEmpty())
                    if (res.isFailure) {
                        Toast.makeText(this@PartyActivity, res.exceptionOrNull()?.message ?: "Enter valid display name", Toast.LENGTH_SHORT).show()
                        return@setOnClickListener
                    }
                    val nick = res.getOrThrow()
                    UserVaultManager.setGuestProfile(this@PartyActivity, nick)
                    val code = PartyRoomManager.createParty(this@PartyActivity, nick)
                    Toast.makeText(this@PartyActivity, "Party #$code is live!", Toast.LENGTH_SHORT).show()
                }
            })
            setupCol.addView(hostCard)

            val joinCard = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = when {
                    theme.isNothingMono -> MusicThemeManager.dotCardDrawable(theme, 24f, dp, highlighted = false)
                    theme.isGlass -> LiquidGlassDrawable(theme, 24f, dp, highlighted = false)
                    else -> MusicThemeManager.cardDrawable(theme, 24f, dp)
                }
                setPadding((18 * dp).toInt(), (18 * dp).toInt(), (18 * dp).toInt(), (18 * dp).toInt())
            }
            joinCard.addView(TextView(this).apply {
                text = "JOIN WITH 4-DIGIT CODE"
                textSize = 11f
                letterSpacing = 0.08f
                typeface = Typeface.MONOSPACE
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(theme.accentColor)
                setPadding(0, 0, 0, (10 * dp).toInt())
            })
            val joinRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val codeEt = EditText(this).apply {
                hint = "4829"
                gravity = Gravity.CENTER
                inputType = InputType.TYPE_CLASS_NUMBER
                filters = arrayOf(InputFilter.LengthFilter(4))
                textSize = 20f
                letterSpacing = 0.22f
                typeface = Typeface.MONOSPACE
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(theme.primaryTextColor)
                setHintTextColor(theme.mutedTextColor)
                setPadding((14 * dp).toInt(), (12 * dp).toInt(), (14 * dp).toInt(), (12 * dp).toInt())
                background = MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 16f, dp)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = (10 * dp).toInt()
                }
            }
            joinRow.addView(codeEt)
            joinRow.addView(TextView(this).apply {
                text = "Join Live"
                textSize = 14f
                setTypeface(null, Typeface.BOLD)
                setTextColor(MusicThemeManager.ctaTextColor(theme))
                background = MusicThemeManager.ctaDrawable(theme, 16f, dp)
                setPadding((18 * dp).toInt(), (13 * dp).toInt(), (18 * dp).toInt(), (13 * dp).toInt())
                setOnClickListener {
                    MusicHaptics.confirm(it)
                    val res = UserVaultManager.validateGuestName(nickEt.text?.toString().orEmpty())
                    if (res.isFailure) {
                        Toast.makeText(this@PartyActivity, res.exceptionOrNull()?.message ?: "Enter valid display name", Toast.LENGTH_SHORT).show()
                        return@setOnClickListener
                    }
                    val nick = res.getOrThrow()
                    val code = codeEt.text?.toString().orEmpty().trim()
                    if (code.length != 4) {
                        Toast.makeText(this@PartyActivity, "Enter a valid 4-digit code", Toast.LENGTH_SHORT).show()
                        return@setOnClickListener
                    }
                    UserVaultManager.setGuestProfile(this@PartyActivity, nick)
                    PartyRoomManager.joinParty(this@PartyActivity, code, nick) { _, msg ->
                        Toast.makeText(this@PartyActivity, msg, Toast.LENGTH_SHORT).show()
                    }
                }
            })
            joinCard.addView(joinRow)
            setupCol.addView(joinCard)
            setupScroll.addView(setupCol)
            bodyHolder.addView(setupScroll)
            if (!MusicThemeManager.isReducedMotion(this)) {
                listOf(hostCard, joinCard).forEachIndexed { idx, card ->
                    card.alpha = 0f
                    card.translationY = 18f * dp
                    card.animate().alpha(1f).translationY(0f).setStartDelay(idx * 70L).setDuration(260L).start()
                }
            }
            return
        }

        // ======================= ACTIVE PARTY STUDIO =======================
        syncBadgeTv.visibility = View.VISIBLE
        headerTitleTv.text = "Room #${st.roomCode}"
        headerSubTv.text = if (st.isHost) {
            "HOSTING • ${st.membersSeen.size.coerceAtLeast(1)} ONLINE"
        } else {
            "SYNCED TO ${st.hostName.uppercase()} • ${st.membersSeen.size.coerceAtLeast(1)} ONLINE"
        }

        // 1) Compact Uncluttered Action Strip
        val roomStrip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, (2 * dp).toInt(), 0, (8 * dp).toInt())
        }
        roomStrip.addView(TextView(this).apply {
            text = "⧉ #${st.roomCode}"
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(theme.primaryTextColor)
            background = MusicThemeManager.pillDrawable(theme.surfaceColor, theme.strokeColor, 12f, dp)
            setPadding((10 * dp).toInt(), (6 * dp).toInt(), (10 * dp).toInt(), (6 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = (6 * dp).toInt()
            }
            setOnClickListener {
                MusicHaptics.confirm(it)
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("DotMelo Party Code", st.roomCode))
                Toast.makeText(this@PartyActivity, "Copied #${st.roomCode}", Toast.LENGTH_SHORT).show()
            }
        })
        roomStrip.addView(TextView(this).apply {
            text = "↗ Invite"
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
            setTextColor(MusicThemeManager.ctaTextColor(theme))
            background = MusicThemeManager.ctaDrawable(theme, 12f, dp)
            setPadding((11 * dp).toInt(), (6 * dp).toInt(), (11 * dp).toInt(), (6 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = (6 * dp).toInt()
            }
            setOnClickListener {
                MusicHaptics.confirm(it)
                val link = PartyRoomManager.shareInviteUrl(st.roomCode)
                val songBit = st.syncedTrackTitle.takeIf { s -> s.isNotBlank() }?.let { " — Listening to $it" }.orEmpty()
                val msg = "Join my DotMelo Listening Party$songBit!\nRoom Code: ${st.roomCode}\nOpen directly in DotMelo Android App:\n$link\n\nDownload Android APK: https://adityasaini404.github.io/DotMelo/#download"
                startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, msg)
                }, "Share Party Invite"))
            }
        })
        if (st.isHost) {
            hostDjOpenBtn = TextView(this).apply {
                textSize = 10.5f
                setTypeface(null, Typeface.BOLD)
                setPadding((10 * dp).toInt(), (6 * dp).toInt(), (10 * dp).toInt(), (6 * dp).toInt())
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = (6 * dp).toInt()
                }
                setOnClickListener {
                    MusicHaptics.confirm(it)
                    PartyRoomManager.toggleDjOpen(!PartyRoomManager.roomState.value.djOpen)
                }
            }
            roomStrip.addView(hostDjOpenBtn)
        }
        roomStrip.addView(TextView(this).apply {
            text = "✎ ${st.memberName}"
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
            setTextColor(theme.primaryTextColor)
            background = MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 12f, dp)
            setPadding((10 * dp).toInt(), (6 * dp).toInt(), (10 * dp).toInt(), (6 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = (6 * dp).toInt()
            }
            setOnClickListener { btn ->
                MusicHaptics.tick(btn)
                DotWaveDialogs.showGuestDisplayNameDialog(this@PartyActivity) { updated ->
                    PartyRoomManager.updateMemberDisplayName(this@PartyActivity, updated)
                    (btn as TextView).text = "✎ $updated"
                }
            }
        })
        roomStrip.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) })
        roomStrip.addView(TextView(this).apply {
            text = if (st.isHost) "End" else "Leave"
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#EF4444"))
            background = MusicThemeManager.pillDrawable(Color.parseColor("#24EF4444"), Color.parseColor("#EF4444"), 12f, dp)
            setPadding((11 * dp).toInt(), (6 * dp).toInt(), (11 * dp).toInt(), (6 * dp).toInt())
            setOnClickListener {
                MusicHaptics.confirm(it)
                PartyRoomManager.leaveParty()
                Toast.makeText(this@PartyActivity, "Party ended", Toast.LENGTH_SHORT).show()
            }
        })
        bodyHolder.addView(roomStrip)

        val partScroll = android.widget.HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = (7 * dp).toInt()
            }
        }
        participantsStrip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        partScroll.addView(participantsStrip)
        bodyHolder.addView(partScroll)

        // 2) Spacious Synced Song Player Card with Theme Glow & Wave SeekBar
        val playerCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = when {
                theme.isNothingMono -> MusicThemeManager.dotCardDrawable(theme, 22f, dp, highlighted = true)
                theme.isGlass -> LiquidGlassDrawable(theme, 22f, dp, highlighted = true)
                else -> MusicThemeManager.cardDrawable(theme, 22f, dp, highlighted = true)
            }
            setPadding((14 * dp).toInt(), (13 * dp).toInt(), (14 * dp).toInt(), (12 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (8 * dp).toInt() }
        }
        val topMeta = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (6 * dp).toInt() }
        }
        val artCard = MaterialCardView(this).apply {
            radius = if (theme.uiArchitecture == "material_you") 18f * dp else 14f * dp
            cardElevation = 6f * dp
            strokeWidth = (1.5f * dp).toInt().coerceAtLeast(1)
            strokeColor = ColorUtils.setAlphaComponent(theme.accentColor, 185)
            layoutParams = LinearLayout.LayoutParams((62 * dp).toInt(), (62 * dp).toInt()).apply {
                marginEnd = (12 * dp).toInt()
            }
        }
        playerArtIv = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            setImageResource(R.drawable.ic_music)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT
            )
        }
        artCard.addView(playerArtIv)
        topMeta.addView(artCard)

        val metaCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = (8 * dp).toInt()
            }
        }
        playerBadgeTv = TextView(this).apply {
            text = "● LIVE SYNC READY"
            textSize = 9.5f
            typeface = Typeface.MONOSPACE
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(theme.accentColor)
        }
        playerTitleTv = TextView(this).apply {
            text = "Pick any track or search to play"
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            setTextColor(theme.primaryTextColor)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        playerArtistTv = TextView(this).apply {
            text = "Synced across DotMelo Android Apps"
            textSize = 11.5f
            setTextColor(theme.mutedTextColor)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        metaCol.addView(playerBadgeTv)
        metaCol.addView(playerTitleTv)
        metaCol.addView(playerArtistTv)
        topMeta.addView(metaCol)

        topMeta.addView(TextView(this).apply {
            text = "Stage ↗"
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
            setTextColor(theme.primaryTextColor)
            background = MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 12f, dp)
            setPadding((10 * dp).toInt(), (6 * dp).toInt(), (10 * dp).toInt(), (6 * dp).toInt())
            setOnClickListener {
                MusicHaptics.tick(it)
                if (MusicPlayerController.state.value.currentTrack != null) {
                    startActivity(Intent(this@PartyActivity, MusicPlayerActivity::class.java))
                } else {
                    Toast.makeText(this@PartyActivity, "Play or select a song first", Toast.LENGTH_SHORT).show()
                }
            }
        })
        playerCard.addView(topMeta)

        // Material / Theme-Aware SeekBar Row
        val seekRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (6 * dp).toInt() }
        }
        playerCurTimeTv = TextView(this).apply {
            text = "0:00"
            textSize = 10.5f
            typeface = Typeface.MONOSPACE
            setTextColor(theme.mutedTextColor)
        }
        playerTotTimeTv = TextView(this).apply {
            text = "0:00"
            textSize = 10.5f
            typeface = Typeface.MONOSPACE
            setTextColor(theme.mutedTextColor)
        }
        playerWaveSeek = MusicWaveSeekBar(this).apply {
            max = 1000
            seekStyle = when {
                theme.uiArchitecture == "material_you" -> "m3_wavy"
                theme.isNothingMono -> "nothing_dots"
                else -> MusicThemeManager.getSeekBarStyle(this@PartyActivity)
            }
            activeColor = theme.accentColor
            trackColor = ColorUtils.setAlphaComponent(theme.primaryTextColor, 48)
            thumbColor = if (theme.isNothingMono) theme.primaryTextColor else theme.accentColor
            isEnabled = st.isHost
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = (4 * dp).toInt()
                marginEnd = (4 * dp).toInt()
            }
            onSeekListener = { progress, fromUser, isFinished ->
                if (fromUser && st.isHost) {
                    userSeekingBar = !isFinished
                    val dur = MusicPlayerController.state.value.durationMs
                    if (dur > 0) {
                        val tgt = (dur * progress) / 1000L
                        playerCurTimeTv?.text = formatTimeMs(tgt)
                        if (isFinished) MusicPlayerController.seekTo(tgt)
                    }
                }
            }
        }
        seekRow.addView(playerCurTimeTv)
        seekRow.addView(playerWaveSeek)
        seekRow.addView(playerTotTimeTv)
        playerCard.addView(seekRow)

        val ctrlRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        if (st.isHost) {
            hostShuffleBtn = TextView(this).apply {
                text = "⇄"
                textSize = 13f
                setTypeface(null, Typeface.BOLD)
                setPadding((10 * dp).toInt(), (6 * dp).toInt(), (10 * dp).toInt(), (6 * dp).toInt())
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = (6 * dp).toInt()
                }
                setOnClickListener { MusicHaptics.tick(it); MusicPlayerController.toggleShuffle() }
            }
            ctrlRow.addView(hostShuffleBtn)
            ctrlRow.addView(TextView(this).apply {
                text = "⏮"
                textSize = 14f
                setTextColor(theme.primaryTextColor)
                background = MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 14f, dp)
                setPadding((12 * dp).toInt(), (6 * dp).toInt(), (12 * dp).toInt(), (6 * dp).toInt())
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = (6 * dp).toInt()
                }
                setOnClickListener { MusicHaptics.click(it); MusicPlayerController.skipPrevious() }
            })
            hostPlayPauseBtn = TextView(this).apply {
                text = "▶ Play"
                textSize = 12.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(MusicThemeManager.ctaTextColor(theme))
                background = MusicThemeManager.ctaDrawable(theme, 16f, dp)
                setPadding((16 * dp).toInt(), (7 * dp).toInt(), (16 * dp).toInt(), (7 * dp).toInt())
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = (6 * dp).toInt()
                }
                setOnClickListener {
                    MusicHaptics.confirm(it)
                    if (MusicPlayerController.state.value.currentTrack == null) {
                        selectTab(PartyTab.SEARCH)
                        Toast.makeText(this@PartyActivity, "Search or pick a song to play!", Toast.LENGTH_SHORT).show()
                    } else {
                        MusicPlayerController.togglePlayPause()
                    }
                }
            }
            ctrlRow.addView(hostPlayPauseBtn)
            ctrlRow.addView(TextView(this).apply {
                text = "⏭"
                textSize = 14f
                setTextColor(theme.primaryTextColor)
                background = MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 14f, dp)
                setPadding((12 * dp).toInt(), (6 * dp).toInt(), (12 * dp).toInt(), (6 * dp).toInt())
                setOnClickListener { MusicHaptics.click(it); MusicPlayerController.skipNext() }
            })
        } else {
            ctrlRow.addView(TextView(this).apply {
                text = "↻ Exact Sync"
                textSize = 11.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(MusicThemeManager.ctaTextColor(theme))
                background = MusicThemeManager.ctaDrawable(theme, 14f, dp)
                setPadding((13 * dp).toInt(), (6 * dp).toInt(), (13 * dp).toInt(), (6 * dp).toInt())
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = (6 * dp).toInt()
                }
                setOnClickListener {
                    MusicHaptics.confirm(it)
                    PartyRoomManager.resyncNow(this@PartyActivity) { found ->
                        Toast.makeText(
                            this@PartyActivity,
                            if (found) "Millisecond sync locked!" else "Waiting for Host playback...",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            })
            guestLikeBtn = TextView(this).apply {
                text = "♡ Like"
                textSize = 11.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(theme.primaryTextColor)
                background = MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 14f, dp)
                setPadding((12 * dp).toInt(), (6 * dp).toInt(), (12 * dp).toInt(), (6 * dp).toInt())
                setOnClickListener {
                    MusicHaptics.click(it)
                    MusicPlayerController.state.value.currentTrack?.let { tr ->
                        MusicPlayerController.toggleLike(this@PartyActivity, tr)
                    }
                }
            }
            ctrlRow.addView(guestLikeBtn)
        }
        ctrlRow.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) })
        // Compact Live Audio Mic Controls tucked cleanly on same bar (no cramped extra card!)
        audioStatusTv = TextView(this).apply {
            textSize = 10f
            setTextColor(theme.mutedTextColor)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = (5 * dp).toInt()
            }
        }
        ctrlRow.addView(audioStatusTv)
        if (st.isHost) {
            audioHostToggleBtn = TextView(this).apply {
                textSize = 10.5f
                setTypeface(null, Typeface.BOLD)
                setPadding((9 * dp).toInt(), (6 * dp).toInt(), (9 * dp).toInt(), (6 * dp).toInt())
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = (5 * dp).toInt()
                }
                setOnClickListener {
                    MusicHaptics.confirm(it)
                    PartyRoomManager.toggleLiveAudioAllowed(!PartyRoomManager.roomState.value.liveAudioAllowed)
                }
            }
            ctrlRow.addView(audioHostToggleBtn)
        }
        audioMuteBtn = TextView(this).apply {
            textSize = 10.5f
            setTypeface(null, Typeface.BOLD)
            setPadding((9 * dp).toInt(), (6 * dp).toInt(), (9 * dp).toInt(), (6 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = (5 * dp).toInt()
            }
            setOnClickListener { MusicHaptics.tick(it); PartyRoomManager.toggleLiveAudioMute() }
        }
        ctrlRow.addView(audioMuteBtn)
        audioJoinLeaveBtn = TextView(this).apply {
            textSize = 10.5f
            setTypeface(null, Typeface.BOLD)
            setPadding((10 * dp).toInt(), (6 * dp).toInt(), (10 * dp).toInt(), (6 * dp).toInt())
            setOnClickListener {
                MusicHaptics.confirm(it)
                val curSt = PartyRoomManager.roomState.value
                if (curSt.liveAudioJoined) {
                    PartyRoomManager.leaveLiveAudio()
                } else {
                    if (ContextCompat.checkSelfPermission(this@PartyActivity, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                        micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    } else {
                        PartyRoomManager.joinLiveAudio(this@PartyActivity)
                    }
                }
            }
        }
        ctrlRow.addView(audioJoinLeaveBtn)
        playerCard.addView(ctrlRow)
        bodyHolder.addView(playerCard)

        // Live Host Song Request Alert Banner (shows on any tab if a friend suggested from Web/App!)
        alertBanner = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = MusicThemeManager.pillDrawable(
                ColorUtils.blendARGB(theme.surfaceColor, theme.accentColor, 0.22f),
                theme.accentColor,
                16f,
                dp
            )
            setPadding((12 * dp).toInt(), (8 * dp).toInt(), (10 * dp).toInt(), (8 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (8 * dp).toInt() }
            visibility = View.GONE
        }
        alertBannerTitle = TextView(this).apply {
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setTextColor(theme.primaryTextColor)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = (6 * dp).toInt()
            }
        }
        alertPlayBtn = TextView(this).apply {
            text = "▶ Play"
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
            setTextColor(MusicThemeManager.ctaTextColor(theme))
            background = MusicThemeManager.ctaDrawable(theme, 11f, dp)
            setPadding((10 * dp).toInt(), (5 * dp).toInt(), (10 * dp).toInt(), (5 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = (5 * dp).toInt()
            }
        }
        alertQueueBtn = TextView(this).apply {
            text = "+ Queue"
            textSize = 10.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(theme.primaryTextColor)
            background = MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 11f, dp)
            setPadding((9 * dp).toInt(), (5 * dp).toInt(), (9 * dp).toInt(), (5 * dp).toInt())
        }
        alertBanner?.addView(alertBannerTitle)
        alertBanner?.addView(alertPlayBtn)
        alertBanner?.addView(alertQueueBtn)
        bodyHolder.addView(alertBanner)

        // 3) Sculpted Unified Segmented Studio Switcher
        val tabBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = MusicThemeManager.pillDrawable(
                ColorUtils.setAlphaComponent(theme.surfaceColor, if (theme.isLight) 240 else 210),
                theme.strokeColor,
                16f,
                dp
            )
            setPadding((4 * dp).toInt(), (4 * dp).toInt(), (4 * dp).toInt(), (4 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (8 * dp).toInt() }
        }
        val tabDefs = listOf(
            PartyTab.CHAT to "💬 Chat",
            PartyTab.PLAYLIST to "🎶 Queue",
            PartyTab.SEARCH to "🔍 Suggest",
            PartyTab.REQUESTS to "⏳ Ask (${st.pendingRequests.size})"
        )
        tabDefs.forEachIndexed { idx, (tab, title) ->
            val tv = TextView(this).apply {
                text = title
                gravity = Gravity.CENTER
                textSize = 11.5f
                maxLines = 1
                setTypeface(null, Typeface.BOLD)
                setPadding((6 * dp).toInt(), (7 * dp).toInt(), (6 * dp).toInt(), (7 * dp).toInt())
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx < tabDefs.lastIndex) marginEnd = (3 * dp).toInt()
                }
                setOnClickListener { MusicHaptics.tick(it); selectTab(tab) }
            }
            tabPills[tab] = tv
            tabBar.addView(tv)
        }
        bodyHolder.addView(tabBar)

        // ============ PANEL A: WHATSAPP / TELEGRAM CHAT STUDIO (Full Flexible Height!) ============
        val chatPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = if (theme.isNothingMono) MusicThemeManager.dotCardDrawable(theme, 20f, dp)
            else MusicThemeManager.cardDrawable(theme, 20f, dp)
            setPadding((10 * dp).toInt(), (8 * dp).toInt(), (10 * dp).toInt(), (10 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        val chatHdr = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((4 * dp).toInt(), 0, (4 * dp).toInt(), (6 * dp).toInt())
        }
        chatHdr.addView(TextView(this).apply {
            text = "PARTY MESSAGES • TAP BUBBLE TO REPLY"
            textSize = 9.5f
            letterSpacing = 0.06f
            typeface = Typeface.MONOSPACE
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(theme.accentColor)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        chatHdr.addView(TextView(this).apply {
            text = "🧹 Clear"
            textSize = 10.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(theme.mutedTextColor)
            background = MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 10f, dp)
            setPadding((9 * dp).toInt(), (4 * dp).toInt(), (9 * dp).toInt(), (4 * dp).toInt())
            setOnClickListener {
                MusicHaptics.tick(it)
                PartyRoomManager.clearChat()
                Toast.makeText(this@PartyActivity, "Chat cleared", Toast.LENGTH_SHORT).show()
            }
        })
        chatPanel.addView(chatHdr)

        // Roomy WhatsApp/Telegram Wallpaper Canvas
        chatScrollView = ScrollView(this).apply {
            background = DotGridCardDrawable(
                fillColor = if (theme.isLight) Color.parseColor("#EDF1F8") else Color.parseColor("#0A0C12"),
                strokeColor = theme.strokeColor,
                dotColor = if (theme.isLight) Color.parseColor("#0A0A0C") else Color.WHITE,
                radiusDp = 16f,
                density = dp
            )
            setPadding((10 * dp).toInt(), (10 * dp).toInt(), (10 * dp).toInt(), (10 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f).apply {
                bottomMargin = (7 * dp).toInt()
            }
        }
        chatFeedBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        chatScrollView?.addView(chatFeedBox)
        chatPanel.addView(chatScrollView)

        // Reply Preview Strip (hidden until bubble tapped)
        replyBanner = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = MusicThemeManager.pillDrawable(theme.elevatedColor, theme.accentColor, 12f, dp)
            setPadding((10 * dp).toInt(), (5 * dp).toInt(), (8 * dp).toInt(), (5 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = (6 * dp).toInt()
            }
            visibility = View.GONE
        }
        replyBannerTv = TextView(this).apply {
            textSize = 11f
            setTextColor(theme.primaryTextColor)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        replyBanner?.addView(replyBannerTv)
        replyBanner?.addView(TextView(this).apply {
            text = "✕"
            textSize = 12f
            setTextColor(theme.mutedTextColor)
            setPadding((8 * dp).toInt(), (2 * dp).toInt(), (4 * dp).toInt(), (2 * dp).toInt())
            setOnClickListener {
                pendingReplyTo = null
                replyBanner?.visibility = View.GONE
            }
        })
        chatPanel.addView(replyBanner)

        // Collapsible Quick Reaction Bar (toggled by 😊 pill so composer stays clean!)
        emojiTray = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = (6 * dp).toInt()
            }
            visibility = View.GONE
        }
        listOf("🔥", "❤️", "🔁", "🕺", "👏", "Drop!", "⚡").forEachIndexed { idx, tag ->
            emojiTray?.addView(TextView(this).apply {
                text = tag
                gravity = Gravity.CENTER
                textSize = 12f
                setTextColor(theme.primaryTextColor)
                background = MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 12f, dp)
                setPadding((4 * dp).toInt(), (6 * dp).toInt(), (4 * dp).toInt(), (6 * dp).toInt())
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx < 6) marginEnd = (4 * dp).toInt()
                }
                setOnClickListener {
                    MusicHaptics.click(it)
                    PartyRoomManager.sendReaction(tag, pendingReplyTo)
                    pendingReplyTo = null
                    replyBanner?.visibility = View.GONE
                    emojiTray?.visibility = View.GONE
                }
            })
        }
        chatPanel.addView(emojiTray)

        // Telegram-Style Pill Composer Bar
        val chatInputRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 24f, dp)
            setPadding((6 * dp).toInt(), (4 * dp).toInt(), (5 * dp).toInt(), (4 * dp).toInt())
        }
        chatInputRow.addView(TextView(this).apply {
            text = "😊"
            textSize = 16f
            gravity = Gravity.CENTER
            setPadding((7 * dp).toInt(), (5 * dp).toInt(), (6 * dp).toInt(), (5 * dp).toInt())
            setOnClickListener {
                MusicHaptics.tick(it)
                emojiTray?.isVisible = emojiTray?.isVisible != true
            }
        })
        val chatEt = EditText(this).apply {
            hint = "Message #${st.roomCode}..."
            maxLines = 2
            textSize = 13.5f
            imeOptions = EditorInfo.IME_ACTION_SEND
            background = null
            setTextColor(theme.primaryTextColor)
            setHintTextColor(theme.mutedTextColor)
            setPadding((4 * dp).toInt(), (7 * dp).toInt(), (6 * dp).toInt(), (7 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        chatInputRow.addView(chatEt)
        chatInputRow.addView(TextView(this).apply {
            text = "♪"
            textSize = 14.5f
            gravity = Gravity.CENTER
            setTypeface(null, Typeface.BOLD)
            setTextColor(theme.accentColor)
            background = MusicThemeManager.pillDrawable(theme.surfaceColor, theme.strokeColor, 14f, dp)
            setPadding((9 * dp).toInt(), (5 * dp).toInt(), (9 * dp).toInt(), (5 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = (6 * dp).toInt()
            }
            setOnClickListener {
                MusicHaptics.tick(it)
                selectTab(PartyTab.SEARCH)
            }
        })
        fun doSendChat() {
            val txt = chatEt.text?.toString().orEmpty().trim()
            if (txt.isNotBlank()) {
                PartyRoomManager.sendReaction(txt, pendingReplyTo)
                chatEt.setText("")
                pendingReplyTo = null
                replyBanner?.visibility = View.GONE
            }
        }
        chatEt.setOnEditorActionListener { _, aid, _ ->
            if (aid == EditorInfo.IME_ACTION_SEND) { doSendChat(); true } else false
        }
        chatInputRow.addView(TextView(this).apply {
            text = "➤"
            gravity = Gravity.CENTER
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            setTextColor(MusicThemeManager.ctaTextColor(theme))
            background = MusicThemeManager.ctaDrawable(theme, 20f, dp)
            layoutParams = LinearLayout.LayoutParams((38 * dp).toInt(), (38 * dp).toInt())
            setOnClickListener { MusicHaptics.confirm(it); doSendChat() }
        })
        chatPanel.addView(chatInputRow)
        tabContainers[PartyTab.CHAT] = chatPanel
        bodyHolder.addView(chatPanel)

        // ============ PANEL B: FULL SYNCED PLAYLIST QUEUE ============
        val playlistPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = MusicThemeManager.cardDrawable(theme, 20f, dp)
            setPadding((12 * dp).toInt(), (10 * dp).toInt(), (12 * dp).toInt(), (10 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        val playlistScroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT)
        }
        playlistBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        playlistScroll.addView(playlistBox)
        playlistPanel.addView(playlistScroll)
        tabContainers[PartyTab.PLAYLIST] = playlistPanel
        bodyHolder.addView(playlistPanel)

        // ============ PANEL C: IN-PARTY SONG SEARCH & SUGGEST ============
        val searchPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = MusicThemeManager.cardDrawable(theme, 20f, dp)
            setPadding((12 * dp).toInt(), (10 * dp).toInt(), (12 * dp).toInt(), (10 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        searchPanel.addView(TextView(this).apply {
            text = if (st.isHost) "SEARCH SONG TO PLAY OR QUEUE" else "SEARCH & SUGGEST SONG TO HOST"
            textSize = 10.5f
            letterSpacing = 0.08f
            setTypeface(null, Typeface.BOLD)
            setTextColor(theme.accentColor)
            setPadding(0, 0, 0, (7 * dp).toInt())
        })
        val searchBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = (8 * dp).toInt()
            }
        }
        val queryEt = EditText(this).apply {
            hint = "Search song or artist (e.g. Tum Hi Ho)..."
            maxLines = 1
            textSize = 13.5f
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            inputType = InputType.TYPE_CLASS_TEXT
            setTextColor(theme.primaryTextColor)
            setHintTextColor(theme.mutedTextColor)
            setPadding((12 * dp).toInt(), (9 * dp).toInt(), (12 * dp).toInt(), (9 * dp).toInt())
            background = MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 14f, dp)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = (7 * dp).toInt()
            }
        }
        val searchBtn = TextView(this).apply {
            text = "Search"
            textSize = 12.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(MusicThemeManager.ctaTextColor(theme))
            background = MusicThemeManager.ctaDrawable(theme, 14f, dp)
            setPadding((14 * dp).toInt(), (9 * dp).toInt(), (14 * dp).toInt(), (9 * dp).toInt())
        }
        searchBar.addView(queryEt)
        searchBar.addView(searchBtn)
        searchPanel.addView(searchBar)

        searchProgress = MusicThemeManager.createExpressiveLoader(this, theme, 34).apply {
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams((34 * dp).toInt(), (34 * dp).toInt()).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = (6 * dp).toInt()
            }
        }
        searchPanel.addView(searchProgress)
        val searchScroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        searchResultsBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        searchScroll.addView(searchResultsBox)
        searchPanel.addView(searchScroll)

        fun runSearch(customQuery: String? = null) {
            val q = (customQuery ?: queryEt.text?.toString().orEmpty()).trim()
            if (q.length < 2) {
                Toast.makeText(this@PartyActivity, "Type at least 2 letters", Toast.LENGTH_SHORT).show()
                return
            }
            searchProgress?.visibility = View.VISIBLE
            searchResultsBox?.removeAllViews()
            lifecycleScope.launch {
                val results = withContext(Dispatchers.IO) {
                    MusicRepository.searchTracks(q, limit = 12, filter = MusicSourceFilter.ALL)
                }
                if (isFinishing || isDestroyed) return@launch
                searchProgress?.visibility = View.GONE
                val box = searchResultsBox ?: return@launch
                box.removeAllViews()
                if (results.isEmpty()) {
                    box.addView(TextView(this@PartyActivity).apply {
                        text = "No matching tracks found for '$q'"
                        textSize = 11.5f
                        setTextColor(theme.mutedTextColor)
                    })
                    return@launch
                }
                results.take(10).forEach { track ->
                    val row = LinearLayout(this@PartyActivity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        background = MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 14f, dp)
                        setPadding((9 * dp).toInt(), (7 * dp).toInt(), (9 * dp).toInt(), (7 * dp).toInt())
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { bottomMargin = (6 * dp).toInt() }
                    }
                    val tc = MaterialCardView(this@PartyActivity).apply {
                        radius = 10f * dp
                        strokeWidth = 0
                        layoutParams = LinearLayout.LayoutParams((42 * dp).toInt(), (42 * dp).toInt()).apply {
                            marginEnd = (10 * dp).toInt()
                        }
                    }
                    tc.addView(ImageView(this@PartyActivity).apply {
                        scaleType = ImageView.ScaleType.CENTER_CROP
                        setImageResource(R.drawable.ic_music)
                        if (track.imageUrl.isNotBlank()) load(track.imageUrl) { crossfade(true) }
                        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT)
                    })
                    row.addView(tc)

                    val col = LinearLayout(this@PartyActivity).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                            marginEnd = (6 * dp).toInt()
                        }
                    }
                    col.addView(TextView(this@PartyActivity).apply {
                        text = track.title
                        textSize = 12.5f
                        setTypeface(null, Typeface.BOLD)
                        setTextColor(theme.primaryTextColor)
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                    })
                    col.addView(TextView(this@PartyActivity).apply {
                        val dur = if (track.durationSec > 0) " • ${track.formattedDuration()}" else ""
                        text = "${track.artist}$dur"
                        textSize = 10.5f
                        setTextColor(theme.mutedTextColor)
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                    })
                    row.addView(col)

                    val isH = PartyRoomManager.roomState.value.isHost
                    if (isH) {
                        row.addView(TextView(this@PartyActivity).apply {
                            text = "+ Queue"
                            textSize = 10.5f
                            setTypeface(null, Typeface.BOLD)
                            setTextColor(theme.primaryTextColor)
                            background = MusicThemeManager.pillDrawable(theme.surfaceColor, theme.strokeColor, 11f, dp)
                            setPadding((8 * dp).toInt(), (6 * dp).toInt(), (8 * dp).toInt(), (6 * dp).toInt())
                            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                                marginEnd = (5 * dp).toInt()
                            }
                            setOnClickListener {
                                MusicHaptics.tick(it)
                                PartyRoomManager.suggestOrPlayTrack(track, addToQueueOnly = true)
                                Toast.makeText(this@PartyActivity, "Added '${track.title}' to Party Queue", Toast.LENGTH_SHORT).show()
                            }
                        })
                    }
                    row.addView(TextView(this@PartyActivity).apply {
                        text = if (isH) "▶ Play" else "♪ Suggest"
                        textSize = 11f
                        setTypeface(null, Typeface.BOLD)
                        setTextColor(MusicThemeManager.ctaTextColor(theme))
                        background = MusicThemeManager.ctaDrawable(theme, 11f, dp)
                        setPadding((10 * dp).toInt(), (6 * dp).toInt(), (10 * dp).toInt(), (6 * dp).toInt())
                        setOnClickListener { btn ->
                            MusicHaptics.confirm(btn)
                            PartyRoomManager.suggestOrPlayTrack(track, addToQueueOnly = false)
                            if (isH) {
                                Toast.makeText(this@PartyActivity, "Playing '${track.title}'", Toast.LENGTH_SHORT).show()
                            } else {
                                (btn as TextView).text = "Sent ✓"
                                Toast.makeText(this@PartyActivity, "Suggested '${track.title}' to Host!", Toast.LENGTH_SHORT).show()
                            }
                        }
                    })
                    box.addView(row)
                }
            }
        }
        searchBtn.setOnClickListener { MusicHaptics.confirm(it); runSearch() }
        queryEt.setOnEditorActionListener { _, aid, _ ->
            if (aid == EditorInfo.IME_ACTION_SEARCH) { runSearch(); true } else false
        }
        tabContainers[PartyTab.SEARCH] = searchPanel
        bodyHolder.addView(searchPanel)

        // ============ PANEL D: HOST SONG APPROVAL QUEUE ============
        val reqPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = MusicThemeManager.cardDrawable(theme, 20f, dp)
            setPadding((12 * dp).toInt(), (10 * dp).toInt(), (12 * dp).toInt(), (10 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        val reqScroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT)
        }
        pendingBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        reqScroll.addView(pendingBox)
        reqPanel.addView(reqScroll)
        tabContainers[PartyTab.REQUESTS] = reqPanel
        bodyHolder.addView(reqPanel)

        updateEmbeddedPlayerUi(MusicPlayerController.state.value, st)
        updateActiveRoomUi(st)
        selectTab(activeTab)
        runSearch("Trending Hindi Songs")
    }

    private fun updateEmbeddedPlayerUi(pb: MusicPlaybackState, st: PartyRoomState) {
        val dp = resources.displayMetrics.density
        val tr = pb.currentTrack
        val displayTitle = tr?.title ?: st.syncedTrackTitle.ifBlank { "No song playing yet" }
        val displayArtist = tr?.artist ?: st.syncedArtist.ifBlank { "Pick from Suggest or Queue tab" }
        val displayImg = tr?.imageUrl?.takeIf { it.isNotBlank() } ?: st.syncedTrackImg

        playerBadgeTv?.text = when {
            pb.isBuffering -> "● BUFFERING STREAM..."
            pb.isPlaying || st.syncedIsPlaying -> "● PLAYING IN PARTY SYNC"
            tr != null -> "❚❚ PAUSED IN PARTY"
            else -> "● WAITING FOR SONG"
        }
        playerTitleTv?.text = displayTitle
        playerArtistTv?.text = displayArtist
        playerArtIv?.let { iv ->
            if (displayImg.isNotBlank()) iv.load(displayImg) { crossfade(true) }
            else iv.setImageResource(R.drawable.ic_music)
        }

        val dur = pb.durationMs.coerceAtLeast((tr?.durationSec ?: 0) * 1000L)
        playerCurTimeTv?.text = formatTimeMs(pb.positionMs)
        playerTotTimeTv?.text = formatTimeMs(dur)
        playerWaveSeek?.isPlayingActive = pb.isPlaying
        if (!userSeekingBar) {
            playerWaveSeek?.progress = if (dur > 0) ((pb.positionMs * 1000L) / dur).toInt().coerceIn(0, 1000) else 0
        }
        hostPlayPauseBtn?.text = if (pb.isPlaying) "❚❚ Pause" else "▶ Play"
        hostShuffleBtn?.let { sb ->
            sb.background = if (pb.shuffleEnabled) MusicThemeManager.ctaDrawable(theme, 12f, dp)
            else MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 12f, dp)
            sb.setTextColor(if (pb.shuffleEnabled) MusicThemeManager.ctaTextColor(theme) else theme.mutedTextColor)
        }
        guestLikeBtn?.let { lb ->
            val liked = tr != null && pb.likedIds.contains(tr.id)
            lb.text = if (liked) "♥ Liked" else "♡ Like"
            lb.setTextColor(if (liked) Color.parseColor("#EC4899") else theme.primaryTextColor)
        }
    }

    override fun onResume() {
        super.onResume()
        PartyRoomManager.ensureConnected()
    }

    private fun updateActiveRoomUi(st: PartyRoomState) {
        val dp = resources.displayMetrics.density
        val onlineCount = maxOf(st.participants.size, st.membersSeen.size, 1)
        headerSubTv.text = if (st.isHost) {
            "HOSTING • $onlineCount ONLINE • ${st.syncedQueue.size} TRACKS"
        } else {
            "SYNCED TO ${st.hostName.uppercase()} • $onlineCount ONLINE"
        }
        syncBadgeTv.text = when {
            !st.connected && st.reconnecting -> "CONNECTING..."
            !st.connected -> "OFFLINE"
            st.isHost -> "LIVE • ${st.connectedBrokers}x"
            st.syncOffsetMs > 0L -> "±${st.syncOffsetMs}ms"
            st.rttMs > 0 -> "${st.rttMs}ms RTT"
            else -> "LOCKED"
        }

        val pSigNames = st.participants.joinToString("|") { "${it.sessionId}:${it.name}:${it.isHost}" } + "|${st.memberSessionId}"
        if (pSigNames != renderedParticipantsSig) {
            renderedParticipantsSig = pSigNames
            renderParticipantChips(st)
        }

        hostDjOpenBtn?.let { djBtn ->
            djBtn.text = if (st.djOpen) "⚡ Auto-Accept" else "🛡 Approve"
            djBtn.background = if (st.djOpen) MusicThemeManager.ctaDrawable(theme, 12f, dp)
            else MusicThemeManager.pillDrawable(theme.surfaceColor, theme.strokeColor, 12f, dp)
            djBtn.setTextColor(if (st.djOpen) MusicThemeManager.ctaTextColor(theme) else theme.mutedTextColor)
        }

        // Live Request Alert Banner
        if (st.isHost && st.pendingRequests.isNotEmpty() && activeTab != PartyTab.REQUESTS) {
            val latestReq = st.pendingRequests.last()
            alertBanner?.visibility = View.VISIBLE
            alertBannerTitle?.text = "🎵 ${latestReq.sender} suggested '${latestReq.track.title}'"
            alertPlayBtn?.setOnClickListener {
                MusicHaptics.confirm(it)
                PartyRoomManager.approveRequest(latestReq.id, addToQueueOnly = false)
            }
            alertQueueBtn?.setOnClickListener {
                MusicHaptics.confirm(it)
                PartyRoomManager.approveRequest(latestReq.id, addToQueueOnly = true)
            }
        } else {
            alertBanner?.visibility = View.GONE
        }

        // Live Audio Micro Strip
        val liveSig = "${st.liveAudioAllowed}|${st.liveAudioJoined}|${st.liveAudioMuted}|${st.liveAudioPeers}|${st.liveAudioStatus}"
        if (liveSig != renderedLiveAudioSig) {
            renderedLiveAudioSig = liveSig
            val canJoinAudio = PartyRoomManager.canUseLiveAudio(st)
            audioStatusTv?.text = when {
                st.liveAudioJoined -> "🎙️ ${st.liveAudioPeers}p"
                canJoinAudio -> ""
                else -> ""
            }
            audioHostToggleBtn?.let { hb ->
                hb.text = if (st.liveAudioAllowed) "🎙 ON" else "🎙 OFF"
                hb.background = if (st.liveAudioAllowed) MusicThemeManager.ctaDrawable(theme, 11f, dp)
                else MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 11f, dp)
                hb.setTextColor(if (st.liveAudioAllowed) MusicThemeManager.ctaTextColor(theme) else theme.primaryTextColor)
            }
            audioJoinLeaveBtn?.let { jb ->
                jb.isVisible = canJoinAudio
                jb.text = if (st.liveAudioJoined) "Leave Mic" else "🎙️ Talk"
                jb.background = if (st.liveAudioJoined) MusicThemeManager.pillDrawable(Color.parseColor("#24EF4444"), Color.parseColor("#EF4444"), 11f, dp)
                else MusicThemeManager.ctaDrawable(theme, 11f, dp)
                jb.setTextColor(if (st.liveAudioJoined) Color.parseColor("#EF4444") else MusicThemeManager.ctaTextColor(theme))
            }
            audioMuteBtn?.let { mb ->
                mb.isVisible = st.liveAudioJoined
                mb.text = if (st.liveAudioMuted) "🔇" else "🎙️"
                mb.background = MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 11f, dp)
                mb.setTextColor(theme.primaryTextColor)
            }
        }

        // Synced Playlist Tab
        val activeQ = if (st.isHost) MusicPlayerController.state.value.queue else st.syncedQueue
        val activeIdx = if (st.isHost) MusicPlayerController.state.value.currentIndex else st.syncedQueueIndex
        tabPills[PartyTab.PLAYLIST]?.text = "🎶 Queue (${activeQ.size})"
        val qSig = activeQ.joinToString(",") { it.id } + "|$activeIdx|${st.isHost}"
        if (qSig != renderedQueueSig) {
            renderedQueueSig = qSig
            renderSyncedPlaylist(activeQ, activeIdx, st.isHost)
        }

        // Host Pending Requests Tab
        tabPills[PartyTab.REQUESTS]?.text = "⏳ Ask (${st.pendingRequests.size})"
        val pSig = st.pendingRequests.joinToString("|") { it.id }
        if (st.isHost && pSig != renderedPendingSig) {
            renderedPendingSig = pSig
            renderPendingRequests(st.pendingRequests)
        }

        // WhatsApp / Telegram Chat Feed (tracks delivery states too!)
        val rSig = st.reactions.joinToString("|") { "${it.id}_${it.requestId}_${it.deliveryState}" }
        if (rSig != renderedReactionSig) {
            renderedReactionSig = rSig
            renderWhatsAppTelegramChat(st.reactions, st.isHost, st.hostName)
        }
    }

    private fun renderParticipantChips(st: PartyRoomState) {
        val strip = participantsStrip ?: return
        val dp = resources.displayMetrics.density
        strip.removeAllViews()
        val list = st.participants.ifEmpty {
            listOf(PartyParticipant(st.memberSessionId.ifBlank { "self" }, st.memberName, st.isHost, System.currentTimeMillis()))
        }
        list.forEach { p ->
            val label = PartyRoomManager.formatDisambiguatedParticipantLabel(p, list)
            val isMe = p.sessionId == st.memberSessionId
            val avColor = if (p.isHost) theme.accentColor else senderColorFor(p.name)
            val chip = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = MusicThemeManager.pillDrawable(
                    if (isMe) ColorUtils.blendARGB(theme.elevatedColor, theme.accentColor, 0.16f) else theme.elevatedColor,
                    if (p.isHost) ColorUtils.setAlphaComponent(theme.accentColor, 155) else theme.strokeColor,
                    14f,
                    dp
                )
                setPadding((5 * dp).toInt(), (4 * dp).toInt(), (9 * dp).toInt(), (4 * dp).toInt())
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = (6 * dp).toInt() }
            }
            chip.addView(TextView(this).apply {
                text = label.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "F"
                gravity = Gravity.CENTER
                textSize = 9.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.WHITE)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(avColor)
                }
                layoutParams = LinearLayout.LayoutParams((18 * dp).toInt(), (18 * dp).toInt()).apply {
                    marginEnd = (5 * dp).toInt()
                }
            })
            chip.addView(TextView(this).apply {
                text = when {
                    p.isHost && isMe -> "$label • HOST"
                    isMe -> "$label (You)"
                    p.isHost -> "$label ★"
                    else -> label
                }
                textSize = 10.5f
                setTypeface(null, if (p.isHost || isMe) Typeface.BOLD else Typeface.NORMAL)
                setTextColor(if (p.isHost) theme.accentColor else theme.primaryTextColor)
            })
            strip.addView(chip)
        }
    }

    private fun renderSyncedPlaylist(queue: List<MusicTrack>, activeIdx: Int, isHost: Boolean) {
        val box = playlistBox ?: return
        val dp = resources.displayMetrics.density
        box.removeAllViews()
        box.addView(TextView(this).apply {
            text = "SYNCED PARTY PLAYLIST (${queue.size} SONGS)"
            textSize = 10.5f
            letterSpacing = 0.08f
            setTypeface(null, Typeface.BOLD)
            setTextColor(theme.accentColor)
            setPadding(0, 0, 0, (8 * dp).toInt())
        })
        if (queue.isEmpty()) {
            box.addView(TextView(this).apply {
                text = if (isHost) "Queue empty. Search or suggest songs in Suggest tab!" else "Waiting for Host to load playlist..."
                textSize = 12f
                setTextColor(theme.mutedTextColor)
            })
            return
        }
        queue.forEachIndexed { idx, track ->
            val playing = idx == activeIdx
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = MusicThemeManager.pillDrawable(
                    if (playing) ColorUtils.blendARGB(theme.elevatedColor, theme.accentColor, 0.2f) else theme.elevatedColor,
                    if (playing) theme.accentColor else theme.strokeColor,
                    14f,
                    dp
                )
                setPadding((10 * dp).toInt(), (8 * dp).toInt(), (10 * dp).toInt(), (8 * dp).toInt())
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (6 * dp).toInt() }
                if (isHost) {
                    setOnClickListener {
                        MusicHaptics.confirm(it)
                        MusicPlayerController.playQueue(this@PartyActivity, queue, idx)
                    }
                }
            }
            row.addView(TextView(this).apply {
                text = if (playing) "▶" else "${idx + 1}"
                textSize = 11.5f
                typeface = Typeface.MONOSPACE
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(if (playing) theme.accentColor else theme.mutedTextColor)
                setPadding((2 * dp).toInt(), 0, (10 * dp).toInt(), 0)
            })
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            col.addView(TextView(this).apply {
                text = track.title
                textSize = 13f
                setTypeface(null, Typeface.BOLD)
                setTextColor(if (playing) theme.accentColor else theme.primaryTextColor)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            col.addView(TextView(this).apply {
                text = track.artist
                textSize = 11f
                setTextColor(theme.mutedTextColor)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            row.addView(col)
            if (playing) {
                row.addView(TextView(this).apply {
                    text = "LIVE"
                    textSize = 9.5f
                    typeface = Typeface.MONOSPACE
                    setTypeface(typeface, Typeface.BOLD)
                    setTextColor(theme.accentColor)
                })
            }
            box.addView(row)
        }
    }

    private fun renderPendingRequests(reqs: List<PartySongRequest>) {
        val box = pendingBox ?: return
        val dp = resources.displayMetrics.density
        box.removeAllViews()
        box.addView(TextView(this).apply {
            text = "HOST SONG APPROVAL QUEUE (${reqs.size})"
            textSize = 10.5f
            letterSpacing = 0.08f
            setTypeface(null, Typeface.BOLD)
            setTextColor(if (reqs.isEmpty()) theme.mutedTextColor else theme.accentColor)
            setPadding(0, 0, 0, (8 * dp).toInt())
        })
        if (reqs.isEmpty()) {
            box.addView(TextView(this).apply {
                text = "No pending requests. Guests can suggest songs from the Android App or Website — or turn Auto-Accept ON above!"
                textSize = 12f
                setTextColor(theme.mutedTextColor)
            })
            return
        }
        reqs.forEach { req ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 15f, dp)
                setPadding((11 * dp).toInt(), (9 * dp).toInt(), (11 * dp).toInt(), (9 * dp).toInt())
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (7 * dp).toInt() }
            }
            row.addView(TextView(this).apply {
                text = req.track.title
                textSize = 13.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(theme.primaryTextColor)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            row.addView(TextView(this).apply {
                text = "${req.track.artist} • Suggested by ${req.sender}"
                textSize = 11f
                setTextColor(theme.mutedTextColor)
                setPadding(0, (1 * dp).toInt(), 0, (8 * dp).toInt())
            })
            val btns = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            btns.addView(TextView(this).apply {
                text = "▶ Play Now"
                gravity = Gravity.CENTER
                textSize = 11.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(MusicThemeManager.ctaTextColor(theme))
                background = MusicThemeManager.ctaDrawable(theme, 11f, dp)
                setPadding((10 * dp).toInt(), (7 * dp).toInt(), (10 * dp).toInt(), (7 * dp).toInt())
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = (6 * dp).toInt() }
                setOnClickListener { MusicHaptics.confirm(it); PartyRoomManager.approveRequest(req.id, addToQueueOnly = false) }
            })
            btns.addView(TextView(this).apply {
                text = "+ Playlist"
                gravity = Gravity.CENTER
                textSize = 11.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(theme.primaryTextColor)
                background = MusicThemeManager.pillDrawable(theme.surfaceColor, theme.strokeColor, 11f, dp)
                setPadding((10 * dp).toInt(), (7 * dp).toInt(), (10 * dp).toInt(), (7 * dp).toInt())
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = (6 * dp).toInt() }
                setOnClickListener { MusicHaptics.confirm(it); PartyRoomManager.approveRequest(req.id, addToQueueOnly = true) }
            })
            btns.addView(TextView(this).apply {
                text = "✕"
                gravity = Gravity.CENTER
                textSize = 12f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#EF4444"))
                background = MusicThemeManager.pillDrawable(Color.parseColor("#24EF4444"), Color.parseColor("#EF4444"), 11f, dp)
                setPadding((13 * dp).toInt(), (7 * dp).toInt(), (13 * dp).toInt(), (7 * dp).toInt())
                setOnClickListener { MusicHaptics.tick(it); PartyRoomManager.rejectRequest(req.id) }
            })
            row.addView(btns)
            box.addView(row)
        }
    }

    private fun renderWhatsAppTelegramChat(list: List<PartyReactionEvent>, isHost: Boolean, hostName: String) {
        val box = chatFeedBox ?: return
        val dp = resources.displayMetrics.density
        box.removeAllViews()
        if (list.isEmpty()) {
            val emptyCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding((16 * dp).toInt(), (24 * dp).toInt(), (16 * dp).toInt(), (16 * dp).toInt())
            }
            emptyCol.addView(TextView(this).apply {
                text = "Party Lounge is Quiet"
                textSize = 14f
                setTypeface(null, Typeface.BOLD)
                setTextColor(theme.primaryTextColor)
                gravity = Gravity.CENTER
            })
            emptyCol.addView(TextView(this).apply {
                text = "Messages & song requests sync live across every connected device."
                textSize = 11.5f
                gravity = Gravity.CENTER
                setTextColor(theme.mutedTextColor)
                setPadding(0, (4 * dp).toInt(), 0, (12 * dp).toInt())
            })
            val starterRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
            }
            listOf("👋 Hey everyone!", "🔥 Drop a track!").forEachIndexed { idx, prompt ->
                starterRow.addView(TextView(this).apply {
                    text = prompt
                    textSize = 11.5f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(theme.accentColor)
                    background = MusicThemeManager.pillDrawable(
                        ColorUtils.setAlphaComponent(theme.accentColor, 22),
                        ColorUtils.setAlphaComponent(theme.accentColor, 130),
                        14f,
                        dp
                    )
                    setPadding((11 * dp).toInt(), (6 * dp).toInt(), (11 * dp).toInt(), (6 * dp).toInt())
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { if (idx == 0) marginEnd = (8 * dp).toInt() }
                    setOnClickListener {
                        MusicHaptics.confirm(it)
                        PartyRoomManager.sendReaction(prompt, null)
                    }
                })
            }
            emptyCol.addView(starterRow)
            box.addView(emptyCol)
            return
        }

        val ordered = list.take(60).asReversed()
        ordered.forEachIndexed { i, ev ->
            val ts = timeFmt.format(Date(ev.tsMs))
            if (ev.kind == "system") {
                val pillWrap = LinearLayout(this).apply {
                    gravity = Gravity.CENTER
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        topMargin = (4 * dp).toInt()
                        bottomMargin = (5 * dp).toInt()
                    }
                }
                pillWrap.addView(TextView(this).apply {
                    text = "${ev.sender} ${ev.text} • $ts"
                    textSize = 10.5f
                    gravity = Gravity.CENTER
                    setTextColor(theme.accentColor)
                    background = MusicThemeManager.pillDrawable(
                        ColorUtils.setAlphaComponent(theme.surfaceColor, 220),
                        theme.strokeColor,
                        12f,
                        dp
                    )
                    setPadding((11 * dp).toInt(), (4 * dp).toInt(), (11 * dp).toInt(), (4 * dp).toInt())
                })
                box.addView(pillWrap)
                return@forEachIndexed
            }

            if (ev.kind == "song_request" && ev.songTrack != null && isHost) {
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    background = bubbleShapeDrawable(
                        ColorUtils.blendARGB(theme.surfaceColor, theme.accentColor, 0.14f),
                        theme.accentColor,
                        isMine = false,
                        dp = dp
                    )
                    setPadding((11 * dp).toInt(), (9 * dp).toInt(), (11 * dp).toInt(), (9 * dp).toInt())
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        topMargin = (3 * dp).toInt()
                        bottomMargin = (6 * dp).toInt()
                        marginEnd = (24 * dp).toInt()
                    }
                }
                card.addView(TextView(this).apply {
                    text = "🎵 SONG SUGGESTION • ${ev.sender.uppercase()}"
                    textSize = 9.5f
                    typeface = Typeface.MONOSPACE
                    setTypeface(typeface, Typeface.BOLD)
                    setTextColor(theme.accentColor)
                })
                val trRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, (5 * dp).toInt(), 0, (7 * dp).toInt())
                }
                val thumbCard = MaterialCardView(this).apply {
                    radius = 9f * dp
                    strokeWidth = 0
                    layoutParams = LinearLayout.LayoutParams((40 * dp).toInt(), (40 * dp).toInt()).apply { marginEnd = (9 * dp).toInt() }
                }
                thumbCard.addView(ImageView(this).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    setImageResource(R.drawable.ic_music)
                    if (ev.songTrack.imageUrl.isNotBlank()) load(ev.songTrack.imageUrl) { crossfade(true) }
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT)
                })
                trRow.addView(thumbCard)
                val tCol = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                }
                tCol.addView(TextView(this).apply {
                    text = ev.songTrack.title
                    textSize = 13f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(theme.primaryTextColor)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
                tCol.addView(TextView(this).apply {
                    text = ev.songTrack.artist
                    textSize = 11f
                    setTextColor(theme.mutedTextColor)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
                trRow.addView(tCol)
                card.addView(trRow)

                val actRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                actRow.addView(TextView(this).apply {
                    text = "▶ Play Now"
                    gravity = Gravity.CENTER
                    textSize = 11f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(MusicThemeManager.ctaTextColor(theme))
                    background = MusicThemeManager.ctaDrawable(theme, 10f, dp)
                    setPadding((10 * dp).toInt(), (6 * dp).toInt(), (10 * dp).toInt(), (6 * dp).toInt())
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = (6 * dp).toInt() }
                    setOnClickListener { MusicHaptics.confirm(it); PartyRoomManager.approveRequest(ev.requestId, addToQueueOnly = false) }
                })
                actRow.addView(TextView(this).apply {
                    text = "+ Queue"
                    gravity = Gravity.CENTER
                    textSize = 11f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(theme.primaryTextColor)
                    background = MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 10f, dp)
                    setPadding((10 * dp).toInt(), (6 * dp).toInt(), (10 * dp).toInt(), (6 * dp).toInt())
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = (6 * dp).toInt() }
                    setOnClickListener { MusicHaptics.confirm(it); PartyRoomManager.approveRequest(ev.requestId, addToQueueOnly = true) }
                })
                actRow.addView(TextView(this).apply {
                    text = "✕"
                    gravity = Gravity.CENTER
                    textSize = 11.5f
                    setTextColor(Color.parseColor("#EF4444"))
                    background = MusicThemeManager.pillDrawable(Color.parseColor("#24EF4444"), Color.parseColor("#EF4444"), 10f, dp)
                    setPadding((11 * dp).toInt(), (6 * dp).toInt(), (11 * dp).toInt(), (6 * dp).toInt())
                    setOnClickListener { MusicHaptics.tick(it); PartyRoomManager.rejectRequest(ev.requestId) }
                })
                card.addView(actRow)
                box.addView(card)
                return@forEachIndexed
            }

            val prev = ordered.getOrNull(i - 1)
            val showHeader = !ev.isMine && (prev == null || prev.kind != "chat" || prev.sender != ev.sender)
            val senderColor = senderColorFor(ev.sender)

            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = if (ev.isMine) Gravity.END else Gravity.START
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = if (showHeader) (6 * dp).toInt() else (2 * dp).toInt()
                    bottomMargin = (2 * dp).toInt()
                }
            }

            if (!ev.isMine) {
                val avatarWrap = FrameLayout(this).apply {
                    layoutParams = LinearLayout.LayoutParams((28 * dp).toInt(), (28 * dp).toInt()).apply {
                        marginEnd = (7 * dp).toInt()
                    }
                }
                if (showHeader) {
                    avatarWrap.addView(TextView(this).apply {
                        text = ev.sender.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "F"
                        gravity = Gravity.CENTER
                        textSize = 11.5f
                        setTypeface(null, Typeface.BOLD)
                        setTextColor(Color.WHITE)
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.OVAL
                            setColor(senderColor)
                        }
                        layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
                    })
                }
                row.addView(avatarWrap)
            }

            val bubbleFill = if (ev.isMine) {
                if (theme.isLight) ColorUtils.blendARGB(theme.surfaceColor, theme.accentColor, 0.17f)
                else ColorUtils.blendARGB(theme.elevatedColor, theme.accentColor, 0.30f)
            } else {
                theme.surfaceColor
            }
            val bubbleStroke = if (ev.isMine) ColorUtils.setAlphaComponent(theme.accentColor, 130) else theme.strokeColor

            val bubble = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = bubbleShapeDrawable(bubbleFill, bubbleStroke, ev.isMine, dp)
                setPadding((11 * dp).toInt(), (7 * dp).toInt(), (11 * dp).toInt(), (6 * dp).toInt())
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    if (ev.isMine) marginStart = (44 * dp).toInt() else marginEnd = (32 * dp).toInt()
                }
                setOnClickListener {
                    MusicHaptics.tick(it)
                    if (ev.isMine && ev.deliveryState == "failed") {
                        PartyRoomManager.retryMessage(ev.id)
                        Toast.makeText(this@PartyActivity, "Retrying message...", Toast.LENGTH_SHORT).show()
                        return@setOnClickListener
                    }
                    pendingReplyTo = ev
                    replyBanner?.visibility = View.VISIBLE
                    replyBannerTv?.text = "↩ Replying to ${ev.sender}: ${ev.text}"
                }
            }

            if (showHeader) {
                val isSenderHost = ev.sender.equals(hostName, true)
                bubble.addView(TextView(this).apply {
                    text = if (isSenderHost) "${ev.sender} • HOST" else ev.sender
                    textSize = 10.5f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(senderColor)
                    setPadding(0, 0, 0, (2 * dp).toInt())
                })
            }

            if (ev.replyToText.isNotBlank()) {
                val quoteBox = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    background = MusicThemeManager.pillDrawable(
                        ColorUtils.setAlphaComponent(theme.primaryTextColor, 16),
                        theme.accentColor,
                        8f,
                        dp
                    )
                    setPadding((8 * dp).toInt(), (4 * dp).toInt(), (8 * dp).toInt(), (4 * dp).toInt())
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = (4 * dp).toInt() }
                }
                quoteBox.addView(TextView(this).apply {
                    text = ev.replyToSender.ifBlank { "Reply" }
                    textSize = 9.5f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(theme.accentColor)
                })
                quoteBox.addView(TextView(this).apply {
                    text = ev.replyToText
                    textSize = 10.5f
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setTextColor(theme.mutedTextColor)
                })
                bubble.addView(quoteBox)
            }

            bubble.addView(TextView(this).apply {
                text = ev.text
                textSize = 13.5f
                setTextColor(theme.primaryTextColor)
            })

            bubble.addView(TextView(this).apply {
                val statusGlyph = when (ev.deliveryState) {
                    "sending" -> " ⏳"
                    "sent" -> " ✓"
                    "failed" -> " ⚠ Tap Retry"
                    else -> " ✓✓"
                }
                text = if (ev.isMine) "$ts$statusGlyph" else ts
                gravity = Gravity.END
                textSize = 9.5f
                setTextColor(
                    when {
                        !ev.isMine -> theme.mutedTextColor
                        ev.deliveryState == "failed" -> Color.parseColor("#EF4444")
                        ev.deliveryState == "delivered" -> theme.accentColor
                        else -> theme.mutedTextColor
                    }
                )
                setPadding((14 * dp).toInt(), (2 * dp).toInt(), 0, 0)
            })

            row.addView(bubble)
            box.addView(row)
        }
        chatScrollView?.post { chatScrollView?.fullScroll(View.FOCUS_DOWN) }
    }
}
