package com.dotmelo.music.music

import android.Manifest
import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.MediaRecorder
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputFilter
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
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
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Full-Screen Dedicated Listening Party Studio Activity:
 * - Instant 4-digit Room Host / Join + Guest Auto-Sync & 1-Tap Re-Sync
 * - Mandatory Host Approval Filter Queue for Guest Song Suggestions
 * - Built-In Song Search & Suggest Picker (Song Name + Suggest / Play Buttons)
 * - Host-Gated Voice Chat (music smoothly ducks instead of pausing) + Enhanced Rich Chat
 */
class PartyActivity : AppCompatActivity() {

    private lateinit var theme: MusicTheme
    private lateinit var rootLayout: LinearLayout
    private lateinit var headerTitleTv: TextView
    private lateinit var headerBadgeTv: TextView
    private lateinit var bodyHolder: LinearLayout

    // Live UI refs inside active room
    private var syncedArtIv: ImageView? = null
    private var syncedTitleTv: TextView? = null
    private var syncedSubTv: TextView? = null
    private var syncedStatusTv: TextView? = null
    private var hostPlayPauseBtn: TextView? = null
    private var guestResyncBtn: TextView? = null
    private var membersTv: TextView? = null
    private var voiceSwitchBtn: TextView? = null
    private var voiceAutoPlayBtn: TextView? = null
    private var voiceTalkBtn: TextView? = null
    private var voiceStatusBannerTv: TextView? = null
    private var pendingBox: LinearLayout? = null
    private var searchResultsBox: LinearLayout? = null
    private var searchProgress: ProgressBar? = null
    private var chatFeedBox: LinearLayout? = null

    private var renderedActive: Boolean? = null
    private var renderedPendingIds: List<String> = emptyList()
    private var renderedReactionSig: String = ""
    private var renderedVoiceEnabled: Boolean? = null

    // Voice Recording state
    private var mediaRecorder: MediaRecorder? = null
    private var recordingFile: File? = null
    private var recordingStartMs: Long = 0L
    private var isRecordingVoice: Boolean = false
    private val uiHandler = Handler(Looper.getMainLooper())
    private val timeFmt = SimpleDateFormat("HH:mm", Locale.getDefault())

    private val micPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            Toast.makeText(this, "Mic granted! Hold or tap 🎙️ Talk to speak.", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(this, "Mic permission denied — Enhanced Chat & Song Suggest remain active!", Toast.LENGTH_LONG).show()
        }
    }

    private val recordTickRunnable = object : Runnable {
        override fun run() {
            if (!isRecordingVoice) return
            val elapsedSec = ((System.currentTimeMillis() - recordingStartMs) / 1000L).toInt()
            voiceTalkBtn?.text = "🔴 Recording 0:${elapsedSec.toString().padStart(2, '0')} / 0:08 (Tap to Send)"
            if (elapsedSec >= 8) {
                stopAndSendVoiceRecording()
            } else {
                uiHandler.postDelayed(this, 250L)
            }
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

        // Top App Bar with guaranteed working Back Button
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((14 * dp).toInt(), (10 * dp).toInt(), (14 * dp).toInt(), (10 * dp).toInt())
        }
        val backBtn = ImageButton(this).apply {
            setImageResource(R.drawable.ic_p_back)
            imageTintList = ColorStateList.valueOf(theme.primaryTextColor)
            background = MusicThemeManager.cardDrawable(theme, 18f, dp)
            setPadding((9 * dp).toInt(), (9 * dp).toInt(), (9 * dp).toInt(), (9 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams((38 * dp).toInt(), (38 * dp).toInt()).apply {
                marginEnd = (10 * dp).toInt()
            }
            setOnClickListener {
                MusicHaptics.tick(it)
                finish()
            }
        }
        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        headerTitleTv = TextView(this).apply {
            text = "Listening Party Pro"
            textSize = 18.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(theme.primaryTextColor)
        }
        headerBadgeTv = TextView(this).apply {
            text = "SYNC • VOICE CHAT • SONG APPROVAL"
            textSize = 10f
            letterSpacing = 0.08f
            typeface = Typeface.MONOSPACE
            setTextColor(theme.accentColor)
        }
        titleCol.addView(headerTitleTv)
        titleCol.addView(headerBadgeTv)
        topBar.addView(backBtn)
        topBar.addView(titleCol)
        rootLayout.addView(topBar)

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }
        bodyHolder = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((16 * dp).toInt(), (4 * dp).toInt(), (16 * dp).toInt(), (28 * dp).toInt())
        }
        scroll.addView(bodyHolder)
        rootLayout.addView(scroll)

        ViewCompat.setOnApplyWindowInsetsListener(rootLayout) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            v.setPadding(0, bars.top, 0, bars.bottom)
            insets
        }
        setContentView(rootLayout)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (isRecordingVoice) {
                    cancelVoiceRecording()
                    return
                }
                finish()
            }
        })

        renderFullScreen(PartyRoomManager.roomState.value)
        observePartyAndPlayback()
    }

    private fun observePartyAndPlayback() {
        lifecycleScope.launch {
            PartyRoomManager.roomState.collectLatest { st ->
                if (st.active != renderedActive) {
                    renderFullScreen(st)
                } else if (st.active) {
                    updateActiveRoomViews(st)
                }
            }
        }
        lifecycleScope.launch {
            MusicPlayerController.state.collectLatest { pb ->
                val st = PartyRoomManager.roomState.value
                if (!st.active) return@collectLatest
                val cur = pb.currentTrack
                if (cur != null) {
                    syncedTitleTv?.text = cur.title
                    syncedSubTv?.text = "${cur.artist} • ${if (pb.isPlaying) "▶ Playing Live" else if (pb.isBuffering) "Buffering..." else "❚❚ Paused"}"
                    syncedArtIv?.let { iv ->
                        if (cur.imageUrl.isNotBlank()) iv.load(cur.imageUrl) { crossfade(true) }
                    }
                    hostPlayPauseBtn?.text = if (pb.isPlaying) "❚❚ Pause" else "▶ Play"
                }
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun renderFullScreen(st: PartyRoomState) {
        val dp = resources.displayMetrics.density
        renderedActive = st.active
        renderedPendingIds = st.pendingRequests.map { it.id }
        renderedReactionSig = st.reactions.joinToString("|") { it.id }
        renderedVoiceEnabled = st.voiceEnabled
        bodyHolder.removeAllViews()

        syncedArtIv = null
        syncedTitleTv = null
        syncedSubTv = null
        syncedStatusTv = null
        hostPlayPauseBtn = null
        guestResyncBtn = null
        membersTv = null
        voiceSwitchBtn = null
        voiceAutoPlayBtn = null
        voiceTalkBtn = null
        voiceStatusBannerTv = null
        pendingBox = null
        searchResultsBox = null
        searchProgress = null
        chatFeedBox = null

        val prefs = getSharedPreferences("nexplay_music_prefs", Context.MODE_PRIVATE)
        val savedNick = prefs.getString("party_nickname", "Friend").orEmpty().ifBlank { "Friend" }

        if (!st.active) {
            headerTitleTv.text = "Listening Party"
            headerBadgeTv.text = "4-DIGIT LIVE SYNC + VOICE + SONG APPROVAL"

            // Card 1: Profile & Start Room
            val hostCard = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = MusicThemeManager.cardDrawable(theme, 22f, dp, highlighted = true)
                setPadding((18 * dp).toInt(), (18 * dp).toInt(), (18 * dp).toInt(), (18 * dp).toInt())
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (14 * dp).toInt() }
            }
            hostCard.addView(TextView(this).apply {
                text = "Start or Join a Live Music Room"
                textSize = 16.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(theme.primaryTextColor)
            })
            hostCard.addView(TextView(this).apply {
                text = "Listen together at the exact millisecond across Android & Laptop/Web, approve guest song suggestions, and talk over Voice Chat while songs keep playing."
                textSize = 12f
                setTextColor(theme.mutedTextColor)
                setPadding(0, (4 * dp).toInt(), 0, (14 * dp).toInt())
            })

            val nickEt = EditText(this).apply {
                setText(savedNick)
                hint = "Your party nickname"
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
                text = "✦ Create 4-Digit Party Room (Host)"
                gravity = Gravity.CENTER
                textSize = 14.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(MusicThemeManager.ctaTextColor(theme))
                background = MusicThemeManager.ctaDrawable(theme, 16f, dp)
                setPadding((16 * dp).toInt(), (14 * dp).toInt(), (16 * dp).toInt(), (14 * dp).toInt())
                setOnClickListener {
                    MusicHaptics.confirm(it)
                    val nick = nickEt.text?.toString().orEmpty().trim().ifBlank { "Host" }
                    prefs.edit().putString("party_nickname", nick).apply()
                    val code = PartyRoomManager.createParty(this@PartyActivity, nick)
                    Toast.makeText(this@PartyActivity, "Party #$code is live!", Toast.LENGTH_SHORT).show()
                }
            })
            bodyHolder.addView(hostCard)

            // Card 2: Join Room
            val joinCard = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = MusicThemeManager.cardDrawable(theme, 22f, dp)
                setPadding((18 * dp).toInt(), (18 * dp).toInt(), (18 * dp).toInt(), (18 * dp).toInt())
            }
            joinCard.addView(TextView(this).apply {
                text = "JOIN A FRIEND'S ROOM"
                textSize = 11f
                letterSpacing = 0.08f
                setTypeface(null, Typeface.BOLD)
                setTextColor(theme.accentColor)
                setPadding(0, 0, 0, (10 * dp).toInt())
            })
            val joinRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val codeEt = EditText(this).apply {
                hint = "4-digit code (e.g. 4829)"
                inputType = InputType.TYPE_CLASS_NUMBER
                filters = arrayOf(InputFilter.LengthFilter(4))
                textSize = 16f
                typeface = Typeface.MONOSPACE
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
                textSize = 13.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(MusicThemeManager.ctaTextColor(theme))
                background = MusicThemeManager.ctaDrawable(theme, 16f, dp)
                setPadding((18 * dp).toInt(), (13 * dp).toInt(), (18 * dp).toInt(), (13 * dp).toInt())
                setOnClickListener {
                    MusicHaptics.confirm(it)
                    val nick = nickEt.text?.toString().orEmpty().trim().ifBlank { "Friend" }
                    prefs.edit().putString("party_nickname", nick).apply()
                    val code = codeEt.text?.toString().orEmpty().trim()
                    if (code.length != 4) {
                        Toast.makeText(this@PartyActivity, "Enter a valid 4-digit Party code", Toast.LENGTH_SHORT).show()
                        return@setOnClickListener
                    }
                    PartyRoomManager.joinParty(this@PartyActivity, code, nick) { _, msg ->
                        Toast.makeText(this@PartyActivity, msg, Toast.LENGTH_SHORT).show()
                    }
                }
            })
            joinCard.addView(joinRow)
            bodyHolder.addView(joinCard)
            return
        }

        // =================== ACTIVE PARTY ROOM STUDIO ===================
        headerTitleTv.text = "Party #${st.roomCode}"
        headerBadgeTv.text = if (st.isHost) "HOSTING LIVE • APPROVAL FILTER ON" else "SYNCED WITH ${st.hostName.uppercase()}"

        // 1) Room Code & Invite Card
        val codeCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = MusicThemeManager.cardDrawable(theme, 20f, dp, highlighted = true)
            setPadding((14 * dp).toInt(), (14 * dp).toInt(), (14 * dp).toInt(), (14 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (12 * dp).toInt() }
        }
        membersTv = TextView(this).apply {
            text = "Room #${st.roomCode} • ${st.membersSeen.size.coerceAtLeast(1)} Online • ${if (st.isHost) "You are Host" else "Guest Mode"}"
            textSize = 11.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(theme.accentColor)
        }
        codeCard.addView(membersTv)
        codeCard.addView(TextView(this).apply {
            text = st.roomCode.toCharArray().joinToString("  ")
            textSize = 32f
            typeface = Typeface.MONOSPACE
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(theme.primaryTextColor)
            setPadding(0, (4 * dp).toInt(), 0, (4 * dp).toInt())
        })
        syncedStatusTv = TextView(this).apply {
            text = st.statusText.ifBlank { "Live sync connected" }
            textSize = 11.5f
            setTextColor(theme.mutedTextColor)
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, (10 * dp).toInt())
        }
        codeCard.addView(syncedStatusTv)

        val inviteRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        inviteRow.addView(TextView(this).apply {
            text = "⧉ Copy"
            gravity = Gravity.CENTER
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setTextColor(theme.primaryTextColor)
            background = MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 13f, dp)
            setPadding((10 * dp).toInt(), (9 * dp).toInt(), (10 * dp).toInt(), (9 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = (6 * dp).toInt() }
            setOnClickListener {
                MusicHaptics.confirm(it)
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("DotMelo Party Code", st.roomCode))
                Toast.makeText(this@PartyActivity, "Copied code ${st.roomCode}", Toast.LENGTH_SHORT).show()
            }
        })
        inviteRow.addView(TextView(this).apply {
            text = "↗ Invite Friends"
            gravity = Gravity.CENTER
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setTextColor(MusicThemeManager.ctaTextColor(theme))
            background = MusicThemeManager.ctaDrawable(theme, 13f, dp)
            setPadding((10 * dp).toInt(), (9 * dp).toInt(), (10 * dp).toInt(), (9 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.3f).apply { marginEnd = (6 * dp).toInt() }
            setOnClickListener {
                MusicHaptics.confirm(it)
                val link = PartyRoomManager.shareInviteUrl(st.roomCode)
                val songBit = st.syncedTrackTitle.takeIf { s -> s.isNotBlank() }?.let { " — Listening to $it" }.orEmpty()
                val msg = "Join my DotMelo Listening Party$songBit!\nTap to open in DotMelo App or Browser:\n$link\n\nCode: ${st.roomCode}"
                startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, msg)
                }, "Share Party Invite"))
            }
        })
        inviteRow.addView(TextView(this).apply {
            text = if (st.isHost) "End" else "Leave"
            gravity = Gravity.CENTER
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#EF4444"))
            background = MusicThemeManager.pillDrawable(Color.parseColor("#24EF4444"), Color.parseColor("#EF4444"), 13f, dp)
            setPadding((12 * dp).toInt(), (9 * dp).toInt(), (12 * dp).toInt(), (9 * dp).toInt())
            setOnClickListener {
                MusicHaptics.confirm(it)
                PartyRoomManager.leaveParty()
                Toast.makeText(this@PartyActivity, "Disconnected from party", Toast.LENGTH_SHORT).show()
            }
        })
        codeCard.addView(inviteRow)
        bodyHolder.addView(codeCard)

        // 2) Live Synced Playback Card (Opens Full Player / Re-Syncs Now)
        val nowCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = MusicThemeManager.cardDrawable(theme, 18f, dp)
            setPadding((12 * dp).toInt(), (12 * dp).toInt(), (12 * dp).toInt(), (12 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (12 * dp).toInt() }
            setOnClickListener {
                if (MusicPlayerController.state.value.currentTrack != null) {
                    startActivity(Intent(this@PartyActivity, MusicPlayerActivity::class.java))
                }
            }
        }
        val artCard = MaterialCardView(this).apply {
            radius = 12f * dp
            strokeWidth = 0
            layoutParams = LinearLayout.LayoutParams((52 * dp).toInt(), (52 * dp).toInt()).apply {
                marginEnd = (12 * dp).toInt()
            }
        }
        syncedArtIv = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            setImageResource(R.drawable.ic_music)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT
            )
        }
        artCard.addView(syncedArtIv)
        nowCard.addView(artCard)

        val pbNow = MusicPlayerController.state.value
        val curTrack = pbNow.currentTrack
        val metaCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = (8 * dp).toInt()
            }
        }
        syncedTitleTv = TextView(this).apply {
            text = curTrack?.title ?: st.syncedTrackTitle.ifBlank { "No song playing yet" }
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            setTextColor(theme.primaryTextColor)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        syncedSubTv = TextView(this).apply {
            val artistStr = curTrack?.artist ?: st.syncedArtist.ifBlank { "Tap Re-Sync or pick a track below" }
            text = "$artistStr • ${if (pbNow.isPlaying) "▶ Playing Live" else "Paused"}"
            textSize = 11.5f
            setTextColor(theme.mutedTextColor)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        metaCol.addView(syncedTitleTv)
        metaCol.addView(syncedSubTv)
        nowCard.addView(metaCol)

        curTrack?.imageUrl?.takeIf { it.isNotBlank() }?.let { syncedArtIv?.load(it) { crossfade(true) } }

        if (st.isHost) {
            hostPlayPauseBtn = TextView(this).apply {
                text = if (pbNow.isPlaying) "❚❚ Pause" else "▶ Play"
                textSize = 11.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(MusicThemeManager.ctaTextColor(theme))
                background = MusicThemeManager.ctaDrawable(theme, 12f, dp)
                setPadding((11 * dp).toInt(), (7 * dp).toInt(), (11 * dp).toInt(), (7 * dp).toInt())
                setOnClickListener {
                    MusicHaptics.confirm(it)
                    if (MusicPlayerController.state.value.currentTrack == null) {
                        Toast.makeText(this@PartyActivity, "Search & pick any song below to play!", Toast.LENGTH_SHORT).show()
                    } else {
                        MusicPlayerController.togglePlayPause()
                    }
                }
            }
            nowCard.addView(hostPlayPauseBtn)
        } else {
            guestResyncBtn = TextView(this).apply {
                text = "↻ Sync Song"
                textSize = 11.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(MusicThemeManager.ctaTextColor(theme))
                background = MusicThemeManager.ctaDrawable(theme, 12f, dp)
                setPadding((11 * dp).toInt(), (7 * dp).toInt(), (11 * dp).toInt(), (7 * dp).toInt())
                setOnClickListener {
                    MusicHaptics.confirm(it)
                    Toast.makeText(this@PartyActivity, "Syncing live audio from #${st.roomCode}...", Toast.LENGTH_SHORT).show()
                    PartyRoomManager.resyncNow(this@PartyActivity) { found ->
                        if (!found) Toast.makeText(this@PartyActivity, "Waiting for Host to play a song", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            nowCard.addView(guestResyncBtn)
        }
        bodyHolder.addView(nowCard)

        // 3) Host-Controlled Voice Chat Studio (Ducks Song Volume Instead of Pausing!)
        val voiceCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = MusicThemeManager.cardDrawable(theme, 18f, dp)
            setPadding((14 * dp).toInt(), (12 * dp).toInt(), (14 * dp).toInt(), (12 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (12 * dp).toInt() }
        }
        val voiceHdrRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (8 * dp).toInt() }
        }
        voiceHdrRow.addView(TextView(this).apply {
            text = "🎙️ Live Voice Chat"
            textSize = 13.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(theme.primaryTextColor)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        voiceAutoPlayBtn = TextView(this).apply {
            text = if (st.voiceAutoPlay) "Auto-Hear: ON" else "Auto-Hear: OFF"
            textSize = 10.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(if (st.voiceAutoPlay) theme.accentColor else theme.mutedTextColor)
            background = MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 11f, dp)
            setPadding((9 * dp).toInt(), (5 * dp).toInt(), (9 * dp).toInt(), (5 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { if (st.isHost) marginEnd = (6 * dp).toInt() }
            setOnClickListener {
                MusicHaptics.tick(it)
                PartyRoomManager.toggleVoiceAutoPlay(!PartyRoomManager.roomState.value.voiceAutoPlay)
            }
        }
        voiceHdrRow.addView(voiceAutoPlayBtn)
        if (st.isHost) {
            voiceSwitchBtn = TextView(this).apply {
                text = if (st.voiceEnabled) "Mic: UNLOCKED" else "Mic: LOCKED"
                textSize = 10.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(if (st.voiceEnabled) MusicThemeManager.ctaTextColor(theme) else theme.primaryTextColor)
                background = if (st.voiceEnabled) MusicThemeManager.ctaDrawable(theme, 11f, dp) else MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 11f, dp)
                setPadding((10 * dp).toInt(), (5 * dp).toInt(), (10 * dp).toInt(), (5 * dp).toInt())
                setOnClickListener {
                    MusicHaptics.confirm(it)
                    PartyRoomManager.toggleVoiceEnabled(!PartyRoomManager.roomState.value.voiceEnabled)
                }
            }
            voiceHdrRow.addView(voiceSwitchBtn)
        }
        voiceCard.addView(voiceHdrRow)

        voiceStatusBannerTv = TextView(this).apply {
            text = when {
                st.activeVoiceSender.isNotBlank() -> "🔊 ${st.activeVoiceSender} is speaking (music softened cleanly)..."
                st.isHost && !st.voiceEnabled -> "Voice chat is locked for guests. Tap 'Mic: LOCKED' above to enable talk, or chat below."
                st.isHost || st.voiceEnabled -> "Music stays playing gently while friends speak (Cross-platform Android ↔ Web)."
                else -> "🔒 Host hasn't turned Voice Chat ON yet — Enhanced Live Chat & Song Suggest ready below!"
            }
            textSize = 11.5f
            setTextColor(theme.mutedTextColor)
            setPadding(0, 0, 0, (8 * dp).toInt())
        }
        voiceCard.addView(voiceStatusBannerTv)

        voiceTalkBtn = TextView(this).apply {
            gravity = Gravity.CENTER
            textSize = 13.5f
            setTypeface(null, Typeface.BOLD)
            setPadding((14 * dp).toInt(), (12 * dp).toInt(), (14 * dp).toInt(), (12 * dp).toInt())
            val canTalk = PartyRoomManager.canGuestUseVoiceChat(st)
            isVisible = canTalk
            text = "🎙️ Tap to Speak (Music Keeps Playing)"
            setTextColor(MusicThemeManager.ctaTextColor(theme))
            background = MusicThemeManager.ctaDrawable(theme, 14f, dp)
            setOnClickListener {
                MusicHaptics.confirm(it)
                if (!PartyRoomManager.canGuestUseVoiceChat(PartyRoomManager.roomState.value)) {
                    Toast.makeText(this@PartyActivity, "Host hasn't unlocked Voice Chat", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                if (ContextCompat.checkSelfPermission(this@PartyActivity, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                    micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    return@setOnClickListener
                }
                if (isRecordingVoice) {
                    stopAndSendVoiceRecording()
                } else {
                    startVoiceRecording()
                }
            }
        }
        voiceCard.addView(voiceTalkBtn)
        bodyHolder.addView(voiceCard)

        // 4) Host Approval Filter Queue (Shows Song Name + Clear Approve / Decline Buttons)
        if (st.isHost) {
            pendingBox = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = MusicThemeManager.cardDrawable(theme, 18f, dp)
                setPadding((14 * dp).toInt(), (12 * dp).toInt(), (14 * dp).toInt(), (12 * dp).toInt())
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (12 * dp).toInt() }
            }
            bodyHolder.addView(pendingBox)
            renderPendingSuggestions(st.pendingRequests)
        }

        // 5) In-Party Song Search & Suggest Picker (Guaranteed Song Name + Functional Suggest/Play Button)
        val searchCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = MusicThemeManager.cardDrawable(theme, 18f, dp)
            setPadding((14 * dp).toInt(), (12 * dp).toInt(), (14 * dp).toInt(), (12 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (12 * dp).toInt() }
        }
        searchCard.addView(TextView(this).apply {
            text = if (st.isHost) "🎵 Search & Play Song for Party" else "🎵 Search & Suggest Song to Host"
            textSize = 13.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(theme.primaryTextColor)
            setPadding(0, 0, 0, (8 * dp).toInt())
        })
        val searchBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (8 * dp).toInt() }
        }
        val songQueryEt = EditText(this).apply {
            hint = "Search song or artist (e.g. Arijit Singh)..."
            maxLines = 1
            textSize = 13f
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            inputType = InputType.TYPE_CLASS_TEXT
            setTextColor(theme.primaryTextColor)
            setHintTextColor(theme.mutedTextColor)
            setPadding((12 * dp).toInt(), (10 * dp).toInt(), (12 * dp).toInt(), (10 * dp).toInt())
            background = MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 14f, dp)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = (8 * dp).toInt()
            }
        }
        val searchBtn = TextView(this).apply {
            text = "Search"
            textSize = 12.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(MusicThemeManager.ctaTextColor(theme))
            background = MusicThemeManager.ctaDrawable(theme, 14f, dp)
            setPadding((14 * dp).toInt(), (10 * dp).toInt(), (14 * dp).toInt(), (10 * dp).toInt())
        }
        searchBar.addView(songQueryEt)
        searchBar.addView(searchBtn)
        searchCard.addView(searchBar)

        searchProgress = ProgressBar(this).apply {
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams((24 * dp).toInt(), (24 * dp).toInt()).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = (6 * dp).toInt()
            }
        }
        searchCard.addView(searchProgress)

        searchResultsBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        searchCard.addView(searchResultsBox)

        fun executePartySongSearch() {
            val q = songQueryEt.text?.toString().orEmpty().trim()
            if (q.length < 2) {
                Toast.makeText(this@PartyActivity, "Type at least 2 letters to search songs", Toast.LENGTH_SHORT).show()
                return
            }
            searchProgress?.visibility = View.VISIBLE
            searchResultsBox?.removeAllViews()
            lifecycleScope.launch {
                val results = withContext(Dispatchers.IO) {
                    MusicRepository.searchTracks(q, limit = 8, filter = MusicSourceFilter.ALL)
                }
                if (isFinishing || isDestroyed) return@launch
                searchProgress?.visibility = View.GONE
                val container = searchResultsBox ?: return@launch
                container.removeAllViews()
                if (results.isEmpty()) {
                    container.addView(TextView(this@PartyActivity).apply {
                        text = "No matching tracks found for '$q'"
                        textSize = 12f
                        setTextColor(theme.mutedTextColor)
                    })
                    return@launch
                }
                results.take(6).forEach { track ->
                    val row = LinearLayout(this@PartyActivity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        background = MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 14f, dp)
                        setPadding((10 * dp).toInt(), (8 * dp).toInt(), (10 * dp).toInt(), (8 * dp).toInt())
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { bottomMargin = (6 * dp).toInt() }
                    }
                    val thumbCard = MaterialCardView(this@PartyActivity).apply {
                        radius = 10f * dp
                        strokeWidth = 0
                        layoutParams = LinearLayout.LayoutParams((42 * dp).toInt(), (42 * dp).toInt()).apply {
                            marginEnd = (10 * dp).toInt()
                        }
                    }
                    val iv = ImageView(this@PartyActivity).apply {
                        scaleType = ImageView.ScaleType.CENTER_CROP
                        setImageResource(R.drawable.ic_music)
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.MATCH_PARENT
                        )
                    }
                    if (track.imageUrl.isNotBlank()) iv.load(track.imageUrl) { crossfade(true) }
                    thumbCard.addView(iv)
                    row.addView(thumbCard)

                    val col = LinearLayout(this@PartyActivity).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                            marginEnd = (8 * dp).toInt()
                        }
                    }
                    col.addView(TextView(this@PartyActivity).apply {
                        text = track.title
                        textSize = 13f
                        setTypeface(null, Typeface.BOLD)
                        setTextColor(theme.primaryTextColor)
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                    })
                    col.addView(TextView(this@PartyActivity).apply {
                        text = "${track.artist} • ${track.displayQualityBadge()}"
                        textSize = 11f
                        setTextColor(theme.mutedTextColor)
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                    })
                    row.addView(col)

                    val curIsHost = PartyRoomManager.roomState.value.isHost
                    val actionBtn = TextView(this@PartyActivity).apply {
                        text = if (curIsHost) "▶ Play Now" else "♪ Suggest"
                        textSize = 11.5f
                        setTypeface(null, Typeface.BOLD)
                        setTextColor(MusicThemeManager.ctaTextColor(theme))
                        background = MusicThemeManager.ctaDrawable(theme, 12f, dp)
                        setPadding((11 * dp).toInt(), (7 * dp).toInt(), (11 * dp).toInt(), (7 * dp).toInt())
                        setOnClickListener { btn ->
                            MusicHaptics.confirm(btn)
                            PartyRoomManager.suggestOrPlayTrack(track)
                            if (curIsHost) {
                                Toast.makeText(this@PartyActivity, "Playing '${track.title}' for everyone!", Toast.LENGTH_SHORT).show()
                            } else {
                                (btn as TextView).text = "Sent ✓"
                                btn.isEnabled = false
                                Toast.makeText(this@PartyActivity, "Suggested '${track.title}' to Host!", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                    row.addView(actionBtn)
                    container.addView(row)
                }
            }
        }
        searchBtn.setOnClickListener { MusicHaptics.confirm(it); executePartySongSearch() }
        songQueryEt.setOnEditorActionListener { _, aid, _ ->
            if (aid == EditorInfo.IME_ACTION_SEARCH) { executePartySongSearch(); true } else false
        }
        bodyHolder.addView(searchCard)

        // 6) Enhanced Live Chat + Quick Hype Pills + Voice Bubbles
        val chatCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = MusicThemeManager.cardDrawable(theme, 18f, dp)
            setPadding((14 * dp).toInt(), (12 * dp).toInt(), (14 * dp).toInt(), (14 * dp).toInt())
        }
        chatCard.addView(TextView(this).apply {
            text = "💬 Live Party Chat & Reactions"
            textSize = 13.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(theme.primaryTextColor)
            setPadding(0, 0, 0, (8 * dp).toInt())
        })

        val hypeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (8 * dp).toInt() }
        }
        listOf("🔥 Drop!", "❤️ Vibe", "🔁 Replay", "🕺 Dance", "👏 Encore").forEachIndexed { idx, tag ->
            hypeRow.addView(TextView(this).apply {
                text = tag
                gravity = Gravity.CENTER
                textSize = 11f
                setTypeface(null, Typeface.BOLD)
                setTextColor(theme.primaryTextColor)
                background = MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 12f, dp)
                setPadding((6 * dp).toInt(), (7 * dp).toInt(), (6 * dp).toInt(), (7 * dp).toInt())
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx < 4) marginEnd = (5 * dp).toInt()
                }
                setOnClickListener {
                    MusicHaptics.click(it)
                    PartyRoomManager.sendReaction(tag)
                }
            })
        }
        chatCard.addView(hypeRow)

        val chatInputRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (10 * dp).toInt() }
        }
        val chatEt = EditText(this).apply {
            hint = "Message everyone in #${st.roomCode}..."
            maxLines = 2
            textSize = 13f
            setTextColor(theme.primaryTextColor)
            setHintTextColor(theme.mutedTextColor)
            setPadding((12 * dp).toInt(), (10 * dp).toInt(), (12 * dp).toInt(), (10 * dp).toInt())
            background = MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 14f, dp)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = (8 * dp).toInt()
            }
        }
        chatInputRow.addView(chatEt)
        chatInputRow.addView(TextView(this).apply {
            text = "Send"
            textSize = 12.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(MusicThemeManager.ctaTextColor(theme))
            background = MusicThemeManager.ctaDrawable(theme, 14f, dp)
            setPadding((15 * dp).toInt(), (10 * dp).toInt(), (15 * dp).toInt(), (10 * dp).toInt())
            setOnClickListener {
                MusicHaptics.confirm(it)
                val msg = chatEt.text?.toString().orEmpty().trim()
                if (msg.isNotBlank()) {
                    PartyRoomManager.sendReaction(msg)
                    chatEt.setText("")
                }
            }
        })
        chatCard.addView(chatInputRow)

        chatFeedBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        chatCard.addView(chatFeedBox)
        renderChatMessages(st.reactions)
        bodyHolder.addView(chatCard)
    }

    private fun updateActiveRoomViews(st: PartyRoomState) {
        headerBadgeTv.text = if (st.isHost) "HOSTING LIVE • APPROVAL FILTER ON" else "SYNCED WITH ${st.hostName.uppercase()}"
        membersTv?.text = "Room #${st.roomCode} • ${st.membersSeen.size.coerceAtLeast(1)} Online • ${if (st.isHost) "You are Host" else "Guest Mode"}"
        syncedStatusTv?.text = st.statusText.ifBlank { "Live sync connected" }
        voiceAutoPlayBtn?.text = if (st.voiceAutoPlay) "Auto-Hear: ON" else "Auto-Hear: OFF"
        voiceAutoPlayBtn?.setTextColor(if (st.voiceAutoPlay) theme.accentColor else theme.mutedTextColor)

        val dp = resources.displayMetrics.density
        voiceSwitchBtn?.let { vb ->
            vb.text = if (st.voiceEnabled) "Mic: UNLOCKED" else "Mic: LOCKED"
            vb.setTextColor(if (st.voiceEnabled) MusicThemeManager.ctaTextColor(theme) else theme.primaryTextColor)
            vb.background = if (st.voiceEnabled) MusicThemeManager.ctaDrawable(theme, 11f, dp) else MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 11f, dp)
        }
        voiceStatusBannerTv?.text = when {
            st.activeVoiceSender.isNotBlank() -> "🔊 ${st.activeVoiceSender} is speaking (music softened cleanly)..."
            st.isHost && !st.voiceEnabled -> "Voice chat is locked for guests. Tap 'Mic: LOCKED' above to enable talk, or chat below."
            st.isHost || st.voiceEnabled -> "Music stays playing gently while friends speak (Cross-platform Android ↔ Web)."
            else -> "🔒 Host hasn't turned Voice Chat ON yet — Enhanced Live Chat & Song Suggest ready below!"
        }
        if (st.voiceEnabled != renderedVoiceEnabled && !isRecordingVoice) {
            renderedVoiceEnabled = st.voiceEnabled
            voiceTalkBtn?.isVisible = PartyRoomManager.canGuestUseVoiceChat(st)
        }

        val curIds = st.pendingRequests.map { it.id }
        if (st.isHost && curIds != renderedPendingIds) {
            renderedPendingIds = curIds
            renderPendingSuggestions(st.pendingRequests)
        }

        val rSig = st.reactions.joinToString("|") { it.id }
        if (rSig != renderedReactionSig) {
            renderedReactionSig = rSig
            renderChatMessages(st.reactions)
        }
    }

    private fun renderPendingSuggestions(reqs: List<PartySongRequest>) {
        val box = pendingBox ?: return
        val dp = resources.displayMetrics.density
        box.removeAllViews()
        box.addView(TextView(this).apply {
            text = "PENDING SONG REQUESTS (${reqs.size}) — HOST APPROVAL FILTER"
            textSize = 11f
            letterSpacing = 0.06f
            setTypeface(null, Typeface.BOLD)
            setTextColor(if (reqs.isEmpty()) theme.mutedTextColor else theme.accentColor)
            setPadding(0, 0, 0, (8 * dp).toInt())
        })
        if (reqs.isEmpty()) {
            box.addView(TextView(this).apply {
                text = "No pending song requests yet. Guests can search & suggest songs below — only tracks you approve will play."
                textSize = 11.5f
                setTextColor(theme.mutedTextColor)
            })
            return
        }
        reqs.forEach { req ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 14f, dp)
                setPadding((10 * dp).toInt(), (9 * dp).toInt(), (10 * dp).toInt(), (9 * dp).toInt())
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (6 * dp).toInt() }
            }
            val meta = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = (8 * dp).toInt()
                }
            }
            meta.addView(TextView(this).apply {
                text = req.track.title
                textSize = 13.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(theme.primaryTextColor)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            meta.addView(TextView(this).apply {
                text = "${req.track.artist} • Suggested by ${req.sender}"
                textSize = 11f
                setTextColor(theme.mutedTextColor)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            row.addView(meta)
            row.addView(TextView(this).apply {
                text = "✓ Approve"
                textSize = 11.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(MusicThemeManager.ctaTextColor(theme))
                background = MusicThemeManager.ctaDrawable(theme, 12f, dp)
                setPadding((11 * dp).toInt(), (7 * dp).toInt(), (11 * dp).toInt(), (7 * dp).toInt())
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = (6 * dp).toInt() }
                setOnClickListener {
                    MusicHaptics.confirm(it)
                    PartyRoomManager.approveRequest(req.id)
                }
            })
            row.addView(TextView(this).apply {
                text = "✕"
                textSize = 12.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#EF4444"))
                background = MusicThemeManager.pillDrawable(Color.parseColor("#24EF4444"), Color.parseColor("#EF4444"), 12f, dp)
                setPadding((10 * dp).toInt(), (7 * dp).toInt(), (10 * dp).toInt(), (7 * dp).toInt())
                setOnClickListener {
                    MusicHaptics.tick(it)
                    PartyRoomManager.rejectRequest(req.id)
                }
            })
            box.addView(row)
        }
    }

    private fun renderChatMessages(list: List<PartyReactionEvent>) {
        val box = chatFeedBox ?: return
        val dp = resources.displayMetrics.density
        box.removeAllViews()
        if (list.isEmpty()) {
            box.addView(TextView(this).apply {
                text = "Connected! Send a message, reaction hype, or voice note."
                textSize = 12f
                setTextColor(theme.mutedTextColor)
                setPadding(0, (4 * dp).toInt(), 0, (4 * dp).toInt())
            })
            return
        }
        list.take(24).forEach { ev ->
            val tsStr = timeFmt.format(Date(ev.tsMs))
            if (ev.kind == "system") {
                box.addView(TextView(this).apply {
                    text = "${ev.sender} ${ev.text} • $tsStr"
                    textSize = 11f
                    gravity = Gravity.CENTER
                    setTextColor(theme.accentColor)
                    setPadding((8 * dp).toInt(), (4 * dp).toInt(), (8 * dp).toInt(), (4 * dp).toInt())
                })
                return@forEach
            }

            val bubbleWrap = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = if (ev.isMine) Gravity.END else Gravity.START
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (6 * dp).toInt() }
            }
            val bubble = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                val bgCol = if (ev.isMine) {
                    ColorUtils.blendARGB(theme.elevatedColor, theme.accentColor, 0.22f)
                } else {
                    theme.elevatedColor
                }
                background = MusicThemeManager.pillDrawable(
                    bgCol,
                    if (ev.isMine) ColorUtils.setAlphaComponent(theme.accentColor, 140) else theme.strokeColor,
                    14f,
                    dp
                )
                setPadding((11 * dp).toInt(), (8 * dp).toInt(), (11 * dp).toInt(), (8 * dp).toInt())
            }
            bubble.addView(TextView(this).apply {
                text = "${ev.sender} • $tsStr"
                textSize = 10f
                setTypeface(null, Typeface.BOLD)
                setTextColor(if (ev.isMine) theme.accentColor else theme.mutedTextColor)
            })
            if (ev.kind == "voice") {
                bubble.addView(TextView(this).apply {
                    text = "▶ ${ev.text} (Tap to Play)"
                    textSize = 12.5f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(theme.primaryTextColor)
                    setPadding(0, (3 * dp).toInt(), 0, 0)
                    setOnClickListener {
                        MusicHaptics.confirm(it)
                        PartyRoomManager.playVoiceMessage(ev)
                    }
                })
            } else {
                bubble.addView(TextView(this).apply {
                    text = ev.text
                    textSize = 13f
                    setTextColor(theme.primaryTextColor)
                    setPadding(0, (2 * dp).toInt(), 0, 0)
                })
            }
            bubbleWrap.addView(bubble)
            box.addView(bubbleWrap)
        }
    }

    @Suppress("DEPRECATION")
    private fun startVoiceRecording() {
        val out = File(cacheDir, "party_rec_${System.currentTimeMillis()}.m4a")
        recordingFile = out
        val rec = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            MediaRecorder(this)
        } else {
            MediaRecorder()
        }
        val ok = runCatching {
            rec.setAudioSource(MediaRecorder.AudioSource.MIC)
            rec.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            rec.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            rec.setAudioSamplingRate(16_000)
            rec.setAudioEncodingBitRate(16_000)
            rec.setAudioChannels(1)
            rec.setOutputFile(out.absolutePath)
            rec.prepare()
            rec.start()
            true
        }.getOrDefault(false)

        if (!ok) {
            runCatching { rec.release() }
            runCatching { out.delete() }
            Toast.makeText(this, "Mic unavailable right now — use Enhanced Chat below", Toast.LENGTH_SHORT).show()
            return
        }
        mediaRecorder = rec
        isRecordingVoice = true
        recordingStartMs = System.currentTimeMillis()
        MusicPlayerController.setVoiceDucking(true)
        uiHandler.post(recordTickRunnable)
    }

    private fun stopAndSendVoiceRecording() {
        if (!isRecordingVoice) return
        isRecordingVoice = false
        uiHandler.removeCallbacks(recordTickRunnable)
        MusicPlayerController.setVoiceDucking(false)
        val durSec = (((System.currentTimeMillis() - recordingStartMs) / 1000L).toInt()).coerceAtLeast(1)
        voiceTalkBtn?.text = "🎙️ Tap to Speak (Music Keeps Playing)"

        runCatching {
            mediaRecorder?.stop()
        }
        runCatching {
            mediaRecorder?.release()
        }
        mediaRecorder = null
        val file = recordingFile
        recordingFile = null
        if (file != null && file.exists()) {
            PartyRoomManager.sendVoiceClip(file, durSec) { ok, msg ->
                if (!ok) Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun cancelVoiceRecording() {
        if (!isRecordingVoice) return
        isRecordingVoice = false
        uiHandler.removeCallbacks(recordTickRunnable)
        MusicPlayerController.setVoiceDucking(false)
        voiceTalkBtn?.text = "🎙️ Tap to Speak (Music Keeps Playing)"
        runCatching { mediaRecorder?.stop() }
        runCatching { mediaRecorder?.release() }
        mediaRecorder = null
        recordingFile?.delete()
        recordingFile = null
    }

    override fun onDestroy() {
        cancelVoiceRecording()
        super.onDestroy()
    }
}
