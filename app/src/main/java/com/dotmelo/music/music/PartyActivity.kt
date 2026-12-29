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
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.SeekBar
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

/**
 * Full-Screen Dedicated Listening Party Studio:
 * - Embedded Interactive Song Player (Cover Art, Title/Artist, Live SeekBar, Controls & Open Full Player)
 * - Full Playlist Queue Sync (all members see & play in lockstep)
 * - Host-Controlled Real-Time WebRTC Live Audio Chat (music keeps playing softly)
 * - Compact Clearable Live Chat ("chota chota") + In-Party Search & Suggest + Host Approval Filter
 */
class PartyActivity : AppCompatActivity() {

    private enum class PartyTab { CHAT, PLAYLIST, SEARCH, REQUESTS }

    private lateinit var theme: MusicTheme
    private lateinit var rootLayout: LinearLayout
    private lateinit var headerTitleTv: TextView
    private lateinit var headerSubTv: TextView
    private lateinit var bodyHolder: LinearLayout

    // Embedded Live Player Refs
    private var playerArtIv: ImageView? = null
    private var playerTitleTv: TextView? = null
    private var playerArtistTv: TextView? = null
    private var playerBadgeTv: TextView? = null
    private var playerSeekBar: SeekBar? = null
    private var playerCurTimeTv: TextView? = null
    private var playerTotTimeTv: TextView? = null
    private var hostPlayPauseBtn: TextView? = null
    private var hostShuffleBtn: TextView? = null
    private var guestLikeBtn: TextView? = null
    private var userSeekingBar: Boolean = false

    // Live Audio Bar Refs
    private var audioHostToggleBtn: TextView? = null
    private var audioJoinLeaveBtn: TextView? = null
    private var audioMuteBtn: TextView? = null
    private var audioStatusTv: TextView? = null

    // Segmented Tab Bar & Panels
    private var activeTab: PartyTab = PartyTab.CHAT
    private val tabPills = mutableMapOf<PartyTab, TextView>()
    private val tabContainers = mutableMapOf<PartyTab, LinearLayout>()
    private var chatFeedBox: LinearLayout? = null
    private var chatScrollView: ScrollView? = null
    private var playlistBox: LinearLayout? = null
    private var pendingBox: LinearLayout? = null
    private var searchResultsBox: LinearLayout? = null
    private var searchProgress: ProgressBar? = null

    private var renderedActive: Boolean? = null
    private var renderedPendingSig: String = ""
    private var renderedReactionSig: String = ""
    private var renderedQueueSig: String = ""
    private var renderedLiveAudioSig: String = ""
    private val timeFmt = SimpleDateFormat("HH:mm", Locale.getDefault())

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

        // Top Bar with reliable Back Button
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((14 * dp).toInt(), (10 * dp).toInt(), (14 * dp).toInt(), (8 * dp).toInt())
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
            text = "Listening Party Studio"
            textSize = 18f
            setTypeface(null, Typeface.BOLD)
            setTextColor(theme.primaryTextColor)
        }
        headerSubTv = TextView(this).apply {
            text = "PLAYLIST SYNC • LIVE AUDIO • COMPACT CHAT"
            textSize = 9.5f
            letterSpacing = 0.08f
            typeface = Typeface.MONOSPACE
            setTextColor(theme.accentColor)
        }
        titleCol.addView(headerTitleTv)
        titleCol.addView(headerSubTv)
        topBar.addView(titleCol)
        rootLayout.addView(topBar)

        val outerScroll = ScrollView(this).apply {
            isFillViewport = true
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        bodyHolder = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((14 * dp).toInt(), (2 * dp).toInt(), (14 * dp).toInt(), (22 * dp).toInt())
        }
        outerScroll.addView(bodyHolder)
        rootLayout.addView(outerScroll)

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

    private fun selectTab(tab: PartyTab) {
        activeTab = tab
        val dp = resources.displayMetrics.density
        val st = PartyRoomManager.roomState.value
        tabPills.forEach { (t, tv) ->
            val on = t == tab
            tv.background = if (on) MusicThemeManager.ctaDrawable(theme, 13f, dp) else MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 13f, dp)
            tv.setTextColor(if (on) MusicThemeManager.ctaTextColor(theme) else theme.mutedTextColor)
            if (t == PartyTab.REQUESTS) tv.isVisible = st.isHost
        }
        tabContainers.forEach { (t, box) ->
            box.isVisible = (t == tab) && (t != PartyTab.REQUESTS || st.isHost)
        }
    }

    private fun renderScreen(st: PartyRoomState) {
        val dp = resources.displayMetrics.density
        renderedActive = st.active
        renderedPendingSig = st.pendingRequests.joinToString("|") { it.id }
        renderedReactionSig = st.reactions.joinToString("|") { it.id }
        renderedQueueSig = ""
        renderedLiveAudioSig = ""
        tabPills.clear()
        tabContainers.clear()
        bodyHolder.removeAllViews()

        playerArtIv = null
        playerTitleTv = null
        playerArtistTv = null
        playerBadgeTv = null
        playerSeekBar = null
        playerCurTimeTv = null
        playerTotTimeTv = null
        hostPlayPauseBtn = null
        hostShuffleBtn = null
        guestLikeBtn = null
        audioHostToggleBtn = null
        audioJoinLeaveBtn = null
        audioMuteBtn = null
        audioStatusTv = null
        chatFeedBox = null
        chatScrollView = null
        playlistBox = null
        pendingBox = null
        searchResultsBox = null
        searchProgress = null

        val prefs = getSharedPreferences("nexplay_music_prefs", Context.MODE_PRIVATE)
        val savedNick = prefs.getString("party_nickname", "Friend").orEmpty().ifBlank { "Friend" }

        if (!st.active) {
            headerTitleTv.text = "Listening Party"
            headerSubTv.text = "SYNCED PLAYLIST + LIVE AUDIO + COMPACT CHAT"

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
                text = "Listen Together in Perfect Sync"
                textSize = 17f
                setTypeface(null, Typeface.BOLD)
                setTextColor(theme.primaryTextColor)
            })
            hostCard.addView(TextView(this).apply {
                text = "Create a 4-digit Party room to sync your entire playlist across phones & laptops, approve guest song suggestions, and talk via Live Audio while songs keep playing."
                textSize = 12f
                setTextColor(theme.mutedTextColor)
                setPadding(0, (4 * dp).toInt(), 0, (14 * dp).toInt())
            })
            val nickEt = EditText(this).apply {
                setText(savedNick)
                hint = "Your name (e.g. Aditya)"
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

            val joinCard = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = MusicThemeManager.cardDrawable(theme, 22f, dp)
                setPadding((18 * dp).toInt(), (18 * dp).toInt(), (18 * dp).toInt(), (18 * dp).toInt())
            }
            joinCard.addView(TextView(this).apply {
                text = "JOIN WITH 4-DIGIT CODE"
                textSize = 10.5f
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
                hint = "e.g. 4829"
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
                        Toast.makeText(this@PartyActivity, "Enter a valid 4-digit code", Toast.LENGTH_SHORT).show()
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

        // ======================= ACTIVE PARTY STUDIO =======================
        headerTitleTv.text = "Room #${st.roomCode}"
        headerSubTv.text = if (st.isHost) {
            "HOSTING • ${st.membersSeen.size.coerceAtLeast(1)} ONLINE • FULL PLAYLIST SYNC"
        } else {
            "SYNCED TO ${st.hostName.uppercase()} • ${st.membersSeen.size.coerceAtLeast(1)} ONLINE"
        }

        // 1) Compact Room Action Strip (Code | Copy | Invite | Leave)
        val roomStrip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = MusicThemeManager.pillDrawable(theme.surfaceColor, theme.strokeColor, 16f, dp)
            setPadding((10 * dp).toInt(), (7 * dp).toInt(), (8 * dp).toInt(), (7 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (10 * dp).toInt() }
        }
        roomStrip.addView(TextView(this).apply {
            text = "#${st.roomCode}"
            textSize = 15f
            typeface = Typeface.MONOSPACE
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(theme.accentColor)
            setPadding((4 * dp).toInt(), 0, (8 * dp).toInt(), 0)
        })
        roomStrip.addView(TextView(this).apply {
            text = "⧉ Copy"
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
            setTextColor(theme.primaryTextColor)
            background = MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 10f, dp)
            setPadding((9 * dp).toInt(), (5 * dp).toInt(), (9 * dp).toInt(), (5 * dp).toInt())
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
            background = MusicThemeManager.ctaDrawable(theme, 10f, dp)
            setPadding((10 * dp).toInt(), (5 * dp).toInt(), (10 * dp).toInt(), (5 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = (6 * dp).toInt()
            }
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
        roomStrip.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) })
        roomStrip.addView(TextView(this).apply {
            text = if (st.isHost) "End" else "Leave"
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#EF4444"))
            background = MusicThemeManager.pillDrawable(Color.parseColor("#24EF4444"), Color.parseColor("#EF4444"), 10f, dp)
            setPadding((10 * dp).toInt(), (5 * dp).toInt(), (10 * dp).toInt(), (5 * dp).toInt())
            setOnClickListener {
                MusicHaptics.confirm(it)
                PartyRoomManager.leaveParty()
                Toast.makeText(this@PartyActivity, "Party ended", Toast.LENGTH_SHORT).show()
            }
        })
        bodyHolder.addView(roomStrip)

        // 2) Full Embedded Interactive Party Song Player Card
        val playerCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = MusicThemeManager.cardDrawable(theme, 20f, dp, highlighted = true)
            setPadding((14 * dp).toInt(), (13 * dp).toInt(), (14 * dp).toInt(), (12 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (10 * dp).toInt() }
        }
        val topMeta = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (8 * dp).toInt() }
        }
        val artCard = MaterialCardView(this).apply {
            radius = 14f * dp
            strokeWidth = (1f * dp).toInt().coerceAtLeast(1)
            strokeColor = ColorUtils.setAlphaComponent(theme.accentColor, 150)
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
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        playerBadgeTv = TextView(this).apply {
            text = "● LIVE PLAYER READY"
            textSize = 9.5f
            typeface = Typeface.MONOSPACE
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(theme.accentColor)
        }
        playerTitleTv = TextView(this).apply {
            text = "Pick any track or open Playlist"
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            setTextColor(theme.primaryTextColor)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        playerArtistTv = TextView(this).apply {
            text = "Synced audio player"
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
            text = "🎧 Full"
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
            setTextColor(theme.primaryTextColor)
            background = MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 11f, dp)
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

        // Interactive Seekbar + Timestamps
        val seekRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (8 * dp).toInt() }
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
        playerSeekBar = SeekBar(this).apply {
            max = 1000
            isEnabled = st.isHost
            progressTintList = ColorStateList.valueOf(theme.accentColor)
            thumbTintList = ColorStateList.valueOf(theme.accentColor)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = (4 * dp).toInt()
                marginEnd = (4 * dp).toInt()
            }
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser && st.isHost) {
                        val dur = MusicPlayerController.state.value.durationMs
                        if (dur > 0) playerCurTimeTv?.text = formatTimeMs((dur * progress) / 1000L)
                    }
                }
                override fun onStartTrackingTouch(sb: SeekBar?) { userSeekingBar = true }
                override fun onStopTrackingTouch(sb: SeekBar?) {
                    userSeekingBar = false
                    if (st.isHost && sb != null) {
                        val dur = MusicPlayerController.state.value.durationMs
                        if (dur > 0) MusicPlayerController.seekTo((dur * sb.progress) / 1000L)
                    }
                }
            })
        }
        seekRow.addView(playerCurTimeTv)
        seekRow.addView(playerSeekBar)
        seekRow.addView(playerTotTimeTv)
        playerCard.addView(seekRow)

        // Player Controls Row
        val ctrlRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        if (st.isHost) {
            hostShuffleBtn = TextView(this).apply {
                text = "⇄ Shuffle"
                textSize = 11f
                setTypeface(null, Typeface.BOLD)
                setPadding((10 * dp).toInt(), (7 * dp).toInt(), (10 * dp).toInt(), (7 * dp).toInt())
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = (8 * dp).toInt()
                }
                setOnClickListener { MusicHaptics.tick(it); MusicPlayerController.toggleShuffle() }
            }
            ctrlRow.addView(hostShuffleBtn)
            ctrlRow.addView(TextView(this).apply {
                text = "⏮"
                textSize = 15f
                gravity = Gravity.CENTER
                setTextColor(theme.primaryTextColor)
                background = MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 14f, dp)
                setPadding((13 * dp).toInt(), (7 * dp).toInt(), (13 * dp).toInt(), (7 * dp).toInt())
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = (8 * dp).toInt()
                }
                setOnClickListener { MusicHaptics.click(it); MusicPlayerController.skipPrevious() }
            })
            hostPlayPauseBtn = TextView(this).apply {
                text = "▶ Play"
                textSize = 13f
                gravity = Gravity.CENTER
                setTypeface(null, Typeface.BOLD)
                setTextColor(MusicThemeManager.ctaTextColor(theme))
                background = MusicThemeManager.ctaDrawable(theme, 16f, dp)
                setPadding((18 * dp).toInt(), (8 * dp).toInt(), (18 * dp).toInt(), (8 * dp).toInt())
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = (8 * dp).toInt()
                }
                setOnClickListener {
                    MusicHaptics.confirm(it)
                    if (MusicPlayerController.state.value.currentTrack == null) {
                        selectTab(PartyTab.SEARCH)
                        Toast.makeText(this@PartyActivity, "Search or pick a song to start playing!", Toast.LENGTH_SHORT).show()
                    } else {
                        MusicPlayerController.togglePlayPause()
                    }
                }
            }
            ctrlRow.addView(hostPlayPauseBtn)
            ctrlRow.addView(TextView(this).apply {
                text = "⏭"
                textSize = 15f
                gravity = Gravity.CENTER
                setTextColor(theme.primaryTextColor)
                background = MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 14f, dp)
                setPadding((13 * dp).toInt(), (7 * dp).toInt(), (13 * dp).toInt(), (7 * dp).toInt())
                setOnClickListener { MusicHaptics.click(it); MusicPlayerController.skipNext() }
            })
        } else {
            ctrlRow.addView(TextView(this).apply {
                text = "↻ Sync Track & Playlist Now"
                textSize = 12f
                setTypeface(null, Typeface.BOLD)
                setTextColor(MusicThemeManager.ctaTextColor(theme))
                background = MusicThemeManager.ctaDrawable(theme, 14f, dp)
                setPadding((14 * dp).toInt(), (8 * dp).toInt(), (14 * dp).toInt(), (8 * dp).toInt())
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = (8 * dp).toInt()
                }
                setOnClickListener {
                    MusicHaptics.confirm(it)
                    PartyRoomManager.resyncNow(this@PartyActivity) { found ->
                        Toast.makeText(
                            this@PartyActivity,
                            if (found) "Synced with Host!" else "Waiting for Host playback...",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            })
            guestLikeBtn = TextView(this).apply {
                text = "♡ Like"
                textSize = 12f
                setTypeface(null, Typeface.BOLD)
                setTextColor(theme.primaryTextColor)
                background = MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 14f, dp)
                setPadding((13 * dp).toInt(), (8 * dp).toInt(), (13 * dp).toInt(), (8 * dp).toInt())
                setOnClickListener {
                    MusicHaptics.click(it)
                    MusicPlayerController.state.value.currentTrack?.let { tr ->
                        MusicPlayerController.toggleLike(this@PartyActivity, tr)
                    }
                }
            }
            ctrlRow.addView(guestLikeBtn)
        }
        playerCard.addView(ctrlRow)
        bodyHolder.addView(playerCard)

        // 3) Compact Real-Time WebRTC Live Audio Room Strip
        val audioCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = MusicThemeManager.pillDrawable(theme.surfaceColor, theme.strokeColor, 16f, dp)
            setPadding((12 * dp).toInt(), (8 * dp).toInt(), (10 * dp).toInt(), (8 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (10 * dp).toInt() }
        }
        audioStatusTv = TextView(this).apply {
            textSize = 11.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(theme.primaryTextColor)
            maxLines = 2
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = (6 * dp).toInt()
            }
        }
        audioCard.addView(audioStatusTv)

        if (st.isHost) {
            audioHostToggleBtn = TextView(this).apply {
                textSize = 11f
                setTypeface(null, Typeface.BOLD)
                setPadding((10 * dp).toInt(), (6 * dp).toInt(), (10 * dp).toInt(), (6 * dp).toInt())
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = (6 * dp).toInt()
                }
                setOnClickListener {
                    MusicHaptics.confirm(it)
                    PartyRoomManager.toggleLiveAudioAllowed(!PartyRoomManager.roomState.value.liveAudioAllowed)
                }
            }
            audioCard.addView(audioHostToggleBtn)
        }

        audioMuteBtn = TextView(this).apply {
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
            setPadding((10 * dp).toInt(), (6 * dp).toInt(), (10 * dp).toInt(), (6 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = (6 * dp).toInt()
            }
            setOnClickListener { MusicHaptics.tick(it); PartyRoomManager.toggleLiveAudioMute() }
        }
        audioCard.addView(audioMuteBtn)

        audioJoinLeaveBtn = TextView(this).apply {
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
            setPadding((11 * dp).toInt(), (6 * dp).toInt(), (11 * dp).toInt(), (6 * dp).toInt())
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
        audioCard.addView(audioJoinLeaveBtn)
        bodyHolder.addView(audioCard)

        // 4) Clean Segmented Studio Tabs (Chat | Playlist | Suggest | Requests)
        val tabBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (10 * dp).toInt() }
        }
        val tabDefs = listOf(
            PartyTab.CHAT to "💬 Chat",
            PartyTab.PLAYLIST to "🎶 Playlist",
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
                setPadding((6 * dp).toInt(), (8 * dp).toInt(), (6 * dp).toInt(), (8 * dp).toInt())
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx < tabDefs.lastIndex) marginEnd = (5 * dp).toInt()
                }
                setOnClickListener { MusicHaptics.tick(it); selectTab(tab) }
            }
            tabPills[tab] = tv
            tabBar.addView(tv)
        }
        bodyHolder.addView(tabBar)

        // ============ PANEL A: COMPACT CLEARABLE CHAT ("chota chota") ============
        val chatPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = MusicThemeManager.cardDrawable(theme, 18f, dp)
            setPadding((12 * dp).toInt(), (10 * dp).toInt(), (12 * dp).toInt(), (12 * dp).toInt())
        }
        val chatHdr = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = (6 * dp).toInt()
            }
        }
        chatHdr.addView(TextView(this).apply {
            text = "PARTY CHAT"
            textSize = 10.5f
            letterSpacing = 0.08f
            setTypeface(null, Typeface.BOLD)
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

        val hypeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = (6 * dp).toInt()
            }
        }
        listOf("🔥", "❤️", "🔁", "🕺", "👏", "Drop!").forEachIndexed { idx, tag ->
            hypeRow.addView(TextView(this).apply {
                text = tag
                gravity = Gravity.CENTER
                textSize = 11f
                setTextColor(theme.primaryTextColor)
                background = MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 10f, dp)
                setPadding((4 * dp).toInt(), (5 * dp).toInt(), (4 * dp).toInt(), (5 * dp).toInt())
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx < 5) marginEnd = (4 * dp).toInt()
                }
                setOnClickListener { MusicHaptics.click(it); PartyRoomManager.sendReaction(tag) }
            })
        }
        chatPanel.addView(hypeRow)

        chatScrollView = ScrollView(this).apply {
            background = MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 12f, dp)
            setPadding((8 * dp).toInt(), (6 * dp).toInt(), (8 * dp).toInt(), (6 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (210 * dp).toInt()
            ).apply { bottomMargin = (8 * dp).toInt() }
        }
        chatFeedBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        chatScrollView?.addView(chatFeedBox)
        chatPanel.addView(chatScrollView)

        val chatInputRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val chatEt = EditText(this).apply {
            hint = "Message in #${st.roomCode}..."
            maxLines = 1
            textSize = 12.5f
            imeOptions = EditorInfo.IME_ACTION_SEND
            setTextColor(theme.primaryTextColor)
            setHintTextColor(theme.mutedTextColor)
            setPadding((11 * dp).toInt(), (8 * dp).toInt(), (11 * dp).toInt(), (8 * dp).toInt())
            background = MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 13f, dp)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = (7 * dp).toInt()
            }
        }
        fun doSendChat() {
            val txt = chatEt.text?.toString().orEmpty().trim()
            if (txt.isNotBlank()) {
                PartyRoomManager.sendReaction(txt)
                chatEt.setText("")
            }
        }
        chatEt.setOnEditorActionListener { _, aid, _ ->
            if (aid == EditorInfo.IME_ACTION_SEND) { doSendChat(); true } else false
        }
        chatInputRow.addView(chatEt)
        chatInputRow.addView(TextView(this).apply {
            text = "Send"
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setTextColor(MusicThemeManager.ctaTextColor(theme))
            background = MusicThemeManager.ctaDrawable(theme, 13f, dp)
            setPadding((14 * dp).toInt(), (8 * dp).toInt(), (14 * dp).toInt(), (8 * dp).toInt())
            setOnClickListener { MusicHaptics.confirm(it); doSendChat() }
        })
        chatPanel.addView(chatInputRow)
        tabContainers[PartyTab.CHAT] = chatPanel
        bodyHolder.addView(chatPanel)

        // ============ PANEL B: FULL SYNCED PLAYLIST QUEUE ============
        val playlistPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = MusicThemeManager.cardDrawable(theme, 18f, dp)
            setPadding((12 * dp).toInt(), (10 * dp).toInt(), (12 * dp).toInt(), (12 * dp).toInt())
        }
        playlistBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        playlistPanel.addView(playlistBox)
        tabContainers[PartyTab.PLAYLIST] = playlistPanel
        bodyHolder.addView(playlistPanel)

        // ============ PANEL C: IN-PARTY SONG SEARCH & SUGGEST ============
        val searchPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = MusicThemeManager.cardDrawable(theme, 18f, dp)
            setPadding((12 * dp).toInt(), (10 * dp).toInt(), (12 * dp).toInt(), (12 * dp).toInt())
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
            textSize = 13f
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            inputType = InputType.TYPE_CLASS_TEXT
            setTextColor(theme.primaryTextColor)
            setHintTextColor(theme.mutedTextColor)
            setPadding((12 * dp).toInt(), (9 * dp).toInt(), (12 * dp).toInt(), (9 * dp).toInt())
            background = MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 13f, dp)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = (7 * dp).toInt()
            }
        }
        val searchBtn = TextView(this).apply {
            text = "Search"
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setTextColor(MusicThemeManager.ctaTextColor(theme))
            background = MusicThemeManager.ctaDrawable(theme, 13f, dp)
            setPadding((13 * dp).toInt(), (9 * dp).toInt(), (13 * dp).toInt(), (9 * dp).toInt())
        }
        searchBar.addView(queryEt)
        searchBar.addView(searchBtn)
        searchPanel.addView(searchBar)

        searchProgress = ProgressBar(this).apply {
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams((24 * dp).toInt(), (24 * dp).toInt()).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = (6 * dp).toInt()
            }
        }
        searchPanel.addView(searchProgress)
        searchResultsBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        searchPanel.addView(searchResultsBox)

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
                    MusicRepository.searchTracks(q, limit = 10, filter = MusicSourceFilter.ALL)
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
                results.take(8).forEach { track ->
                    val row = LinearLayout(this@PartyActivity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        background = MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 13f, dp)
                        setPadding((9 * dp).toInt(), (7 * dp).toInt(), (9 * dp).toInt(), (7 * dp).toInt())
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { bottomMargin = (6 * dp).toInt() }
                    }
                    val tc = MaterialCardView(this@PartyActivity).apply {
                        radius = 9f * dp
                        strokeWidth = 0
                        layoutParams = LinearLayout.LayoutParams((40 * dp).toInt(), (40 * dp).toInt()).apply {
                            marginEnd = (9 * dp).toInt()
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
                            background = MusicThemeManager.pillDrawable(theme.surfaceColor, theme.strokeColor, 10f, dp)
                            setPadding((8 * dp).toInt(), (6 * dp).toInt(), (8 * dp).toInt(), (6 * dp).toInt())
                            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                                marginEnd = (5 * dp).toInt()
                            }
                            setOnClickListener {
                                MusicHaptics.tick(it)
                                PartyRoomManager.suggestOrPlayTrack(track, addToQueueOnly = true)
                                Toast.makeText(this@PartyActivity, "Added '${track.title}' to Party Playlist", Toast.LENGTH_SHORT).show()
                            }
                        })
                    }
                    row.addView(TextView(this@PartyActivity).apply {
                        text = if (isH) "▶ Play" else "♪ Suggest"
                        textSize = 11f
                        setTypeface(null, Typeface.BOLD)
                        setTextColor(MusicThemeManager.ctaTextColor(theme))
                        background = MusicThemeManager.ctaDrawable(theme, 10f, dp)
                        setPadding((10 * dp).toInt(), (6 * dp).toInt(), (10 * dp).toInt(), (6 * dp).toInt())
                        setOnClickListener { btn ->
                            MusicHaptics.confirm(btn)
                            PartyRoomManager.suggestOrPlayTrack(track, addToQueueOnly = false)
                            if (isH) {
                                Toast.makeText(this@PartyActivity, "Playing '${track.title}'", Toast.LENGTH_SHORT).show()
                            } else {
                                (btn as TextView).text = "Sent ✓"
                                btn.isEnabled = false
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
            background = MusicThemeManager.cardDrawable(theme, 18f, dp)
            setPadding((12 * dp).toInt(), (10 * dp).toInt(), (12 * dp).toInt(), (12 * dp).toInt())
        }
        pendingBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        reqPanel.addView(pendingBox)
        tabContainers[PartyTab.REQUESTS] = reqPanel
        bodyHolder.addView(reqPanel)

        // Populate initial dynamic views
        updateEmbeddedPlayerUi(MusicPlayerController.state.value, st)
        updateActiveRoomUi(st)
        selectTab(activeTab)
        runSearch("Trending Hindi Songs")
    }

    private fun updateEmbeddedPlayerUi(pb: MusicPlaybackState, st: PartyRoomState) {
        val dp = resources.displayMetrics.density
        val tr = pb.currentTrack
        val displayTitle = tr?.title ?: st.syncedTrackTitle.ifBlank { "No song playing yet" }
        val displayArtist = tr?.artist ?: st.syncedArtist.ifBlank { "Pick from Suggest or Playlist tab" }
        val displayImg = tr?.imageUrl?.takeIf { it.isNotBlank() } ?: st.syncedTrackImg

        playerBadgeTv?.text = when {
            pb.isBuffering -> "● BUFFERING SYNCED STREAM..."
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
        if (!userSeekingBar) {
            playerSeekBar?.progress = if (dur > 0) ((pb.positionMs * 1000L) / dur).toInt().coerceIn(0, 1000) else 0
        }
        hostPlayPauseBtn?.text = if (pb.isPlaying) "❚❚ Pause" else "▶ Play"
        hostShuffleBtn?.let { sb ->
            sb.background = if (pb.shuffleEnabled) MusicThemeManager.ctaDrawable(theme, 12f, dp) else MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 12f, dp)
            sb.setTextColor(if (pb.shuffleEnabled) MusicThemeManager.ctaTextColor(theme) else theme.mutedTextColor)
        }
        guestLikeBtn?.let { lb ->
            val liked = tr != null && pb.likedIds.contains(tr.id)
            lb.text = if (liked) "♥ Liked" else "♡ Like"
            lb.setTextColor(if (liked) Color.parseColor("#EC4899") else theme.primaryTextColor)
        }
    }

    private fun updateActiveRoomUi(st: PartyRoomState) {
        val dp = resources.displayMetrics.density
        headerSubTv.text = if (st.isHost) {
            "HOSTING • ${st.membersSeen.size.coerceAtLeast(1)} ONLINE • ${st.syncedQueue.size} TRACKS SYNCED"
        } else {
            "SYNCED TO ${st.hostName.uppercase()} • ${st.membersSeen.size.coerceAtLeast(1)} ONLINE"
        }

        // Live Audio Bar State
        val liveSig = "${st.liveAudioAllowed}|${st.liveAudioJoined}|${st.liveAudioMuted}|${st.liveAudioPeers}|${st.liveAudioStatus}"
        if (liveSig != renderedLiveAudioSig) {
            renderedLiveAudioSig = liveSig
            val canJoinAudio = PartyRoomManager.canUseLiveAudio(st)
            audioStatusTv?.text = when {
                st.liveAudioJoined -> "🎙️ ${st.liveAudioStatus.ifBlank { "Live Audio Connected" }} (Song softened cleanly)"
                canJoinAudio -> "🎙️ Live Audio Room is Open — Tap Join to talk live!"
                st.isHost -> "🔒 Live Audio Locked (Tap Unlock to allow real-time mic chat)"
                else -> "🔒 Live Audio OFF (Host controls live mic) • Chat Active"
            }
            audioHostToggleBtn?.let { hb ->
                hb.text = if (st.liveAudioAllowed) "Audio: ON" else "Audio: OFF"
                hb.background = if (st.liveAudioAllowed) MusicThemeManager.ctaDrawable(theme, 11f, dp) else MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 11f, dp)
                hb.setTextColor(if (st.liveAudioAllowed) MusicThemeManager.ctaTextColor(theme) else theme.primaryTextColor)
            }
            audioJoinLeaveBtn?.let { jb ->
                jb.isVisible = canJoinAudio
                jb.text = if (st.liveAudioJoined) "Leave Audio" else "🎙️ Join Audio"
                jb.background = if (st.liveAudioJoined) MusicThemeManager.pillDrawable(Color.parseColor("#24EF4444"), Color.parseColor("#EF4444"), 11f, dp) else MusicThemeManager.ctaDrawable(theme, 11f, dp)
                jb.setTextColor(if (st.liveAudioJoined) Color.parseColor("#EF4444") else MusicThemeManager.ctaTextColor(theme))
            }
            audioMuteBtn?.let { mb ->
                mb.isVisible = st.liveAudioJoined
                mb.text = if (st.liveAudioMuted) "🔇 Unmute" else "🎙️ Mute"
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

        // Compact Chat Feed
        val rSig = st.reactions.joinToString("|") { it.id }
        if (rSig != renderedReactionSig) {
            renderedReactionSig = rSig
            renderCompactChat(st.reactions)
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
                text = if (isHost) "Your queue is empty. Pick or search songs in the Suggest tab!" else "Waiting for Host to load playlist..."
                textSize = 11.5f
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
                    if (playing) ColorUtils.blendARGB(theme.elevatedColor, theme.accentColor, 0.18f) else theme.elevatedColor,
                    if (playing) theme.accentColor else theme.strokeColor,
                    12f,
                    dp
                )
                setPadding((9 * dp).toInt(), (7 * dp).toInt(), (9 * dp).toInt(), (7 * dp).toInt())
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (5 * dp).toInt() }
                if (isHost) {
                    setOnClickListener {
                        MusicHaptics.confirm(it)
                        MusicPlayerController.playQueue(this@PartyActivity, queue, idx)
                    }
                }
            }
            row.addView(TextView(this).apply {
                text = if (playing) "▶" else "${idx + 1}"
                textSize = 11f
                typeface = Typeface.MONOSPACE
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(if (playing) theme.accentColor else theme.mutedTextColor)
                setPadding((2 * dp).toInt(), 0, (9 * dp).toInt(), 0)
            })
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            col.addView(TextView(this).apply {
                text = track.title
                textSize = 12.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(if (playing) theme.accentColor else theme.primaryTextColor)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            col.addView(TextView(this).apply {
                text = track.artist
                textSize = 10.5f
                setTextColor(theme.mutedTextColor)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            row.addView(col)
            if (playing) {
                row.addView(TextView(this).apply {
                    text = "PLAYING"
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
            text = "HOST SONG APPROVAL FILTER (${reqs.size})"
            textSize = 10.5f
            letterSpacing = 0.08f
            setTypeface(null, Typeface.BOLD)
            setTextColor(if (reqs.isEmpty()) theme.mutedTextColor else theme.accentColor)
            setPadding(0, 0, 0, (8 * dp).toInt())
        })
        if (reqs.isEmpty()) {
            box.addView(TextView(this).apply {
                text = "No pending requests. Friends can suggest tracks anytime — approve here to play now or add to the synced playlist."
                textSize = 11.5f
                setTextColor(theme.mutedTextColor)
            })
            return
        }
        reqs.forEach { req ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 13f, dp)
                setPadding((10 * dp).toInt(), (9 * dp).toInt(), (10 * dp).toInt(), (9 * dp).toInt())
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (6 * dp).toInt() }
            }
            row.addView(TextView(this).apply {
                text = req.track.title
                textSize = 13f
                setTypeface(null, Typeface.BOLD)
                setTextColor(theme.primaryTextColor)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            row.addView(TextView(this).apply {
                text = "${req.track.artist} • Suggested by ${req.sender}"
                textSize = 11f
                setTextColor(theme.mutedTextColor)
                setPadding(0, (1 * dp).toInt(), 0, (7 * dp).toInt())
            })
            val btns = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            btns.addView(TextView(this).apply {
                text = "▶ Play Now"
                gravity = Gravity.CENTER
                textSize = 11f
                setTypeface(null, Typeface.BOLD)
                setTextColor(MusicThemeManager.ctaTextColor(theme))
                background = MusicThemeManager.ctaDrawable(theme, 10f, dp)
                setPadding((10 * dp).toInt(), (6 * dp).toInt(), (10 * dp).toInt(), (6 * dp).toInt())
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = (6 * dp).toInt() }
                setOnClickListener { MusicHaptics.confirm(it); PartyRoomManager.approveRequest(req.id, addToQueueOnly = false) }
            })
            btns.addView(TextView(this).apply {
                text = "+ Playlist"
                gravity = Gravity.CENTER
                textSize = 11f
                setTypeface(null, Typeface.BOLD)
                setTextColor(theme.primaryTextColor)
                background = MusicThemeManager.pillDrawable(theme.surfaceColor, theme.strokeColor, 10f, dp)
                setPadding((10 * dp).toInt(), (6 * dp).toInt(), (10 * dp).toInt(), (6 * dp).toInt())
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = (6 * dp).toInt() }
                setOnClickListener { MusicHaptics.confirm(it); PartyRoomManager.approveRequest(req.id, addToQueueOnly = true) }
            })
            btns.addView(TextView(this).apply {
                text = "✕"
                gravity = Gravity.CENTER
                textSize = 11.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#EF4444"))
                background = MusicThemeManager.pillDrawable(Color.parseColor("#24EF4444"), Color.parseColor("#EF4444"), 10f, dp)
                setPadding((12 * dp).toInt(), (6 * dp).toInt(), (12 * dp).toInt(), (6 * dp).toInt())
                setOnClickListener { MusicHaptics.tick(it); PartyRoomManager.rejectRequest(req.id) }
            })
            row.addView(btns)
            box.addView(row)
        }
    }

    private fun renderCompactChat(list: List<PartyReactionEvent>) {
        val box = chatFeedBox ?: return
        val dp = resources.displayMetrics.density
        box.removeAllViews()
        if (list.isEmpty()) {
            box.addView(TextView(this).apply {
                text = "No messages yet — say hi or tap a quick reaction!"
                textSize = 11f
                gravity = Gravity.CENTER
                setTextColor(theme.mutedTextColor)
                setPadding(0, (12 * dp).toInt(), 0, (12 * dp).toInt())
            })
            return
        }
        // Reverse chronological so newest arrives cleanly at the bottom just like modern chat!
        list.take(40).asReversed().forEach { ev ->
            val ts = timeFmt.format(Date(ev.tsMs))
            if (ev.kind == "system") {
                box.addView(TextView(this).apply {
                    text = "${ev.sender} ${ev.text} • $ts"
                    textSize = 10f
                    gravity = Gravity.CENTER
                    setTextColor(theme.accentColor)
                    setPadding((6 * dp).toInt(), (3 * dp).toInt(), (6 * dp).toInt(), (3 * dp).toInt())
                })
                return@forEach
            }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = if (ev.isMine) Gravity.END else Gravity.START
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (4 * dp).toInt() }
            }
            val pill = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = MusicThemeManager.pillDrawable(
                    if (ev.isMine) ColorUtils.blendARGB(theme.surfaceColor, theme.accentColor, 0.22f) else theme.surfaceColor,
                    if (ev.isMine) ColorUtils.setAlphaComponent(theme.accentColor, 130) else theme.strokeColor,
                    11f,
                    dp
                )
                setPadding((8 * dp).toInt(), (4 * dp).toInt(), (9 * dp).toInt(), (5 * dp).toInt())
            }
            pill.addView(TextView(this).apply {
                text = "${ev.sender} · $ts"
                textSize = 9f
                setTypeface(null, Typeface.BOLD)
                setTextColor(if (ev.isMine) theme.accentColor else theme.mutedTextColor)
            })
            pill.addView(TextView(this).apply {
                text = ev.text
                textSize = 11.5f
                setTextColor(theme.primaryTextColor)
            })
            row.addView(pill)
            box.addView(row)
        }
        chatScrollView?.post { chatScrollView?.fullScroll(View.FOCUS_DOWN) }
    }
}
