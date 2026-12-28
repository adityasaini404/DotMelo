package com.dotmelo.music.music

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.graphics.ColorUtils
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.google.android.material.bottomsheet.BottomSheetDialog
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Interactive Listening Party Sheet where users can start a 4-digit Party Room,
 * share the code with friends, join a friend's room, and react live together.
 */
object PartyDialogs {

    fun showPartySheet(ctx: Context, owner: LifecycleOwner) {
        val theme = MusicThemeManager.current(ctx)
        val dp = ctx.resources.displayMetrics.density
        val dialog = BottomSheetDialog(ctx)

        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            val r = 26f * dp
            background = GradientDrawable().apply {
                setColor(MusicThemeManager.modalColor(theme))
                cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
                setStroke((1.1f * dp).toInt().coerceAtLeast(1), theme.strokeColor)
            }
            setPadding((20 * dp).toInt(), (14 * dp).toInt(), (20 * dp).toInt(), (26 * dp).toInt())
        }

        // Top handle
        root.addView(View(ctx).apply {
            background = MusicThemeManager.pillDrawable(
                ColorUtils.setAlphaComponent(theme.primaryTextColor, 72), Color.TRANSPARENT, 3f, dp
            )
            layoutParams = LinearLayout.LayoutParams((42 * dp).toInt(), (4 * dp).toInt()).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = (14 * dp).toInt()
            }
        })

        val headerRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (12 * dp).toInt() }
        }
        val titleCol = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleCol.addView(TextView(ctx).apply {
            text = "✦ Listening Party"
            textSize = 20f
            setTypeface(null, Typeface.BOLD)
            setTextColor(theme.primaryTextColor)
        })
        titleCol.addView(TextView(ctx).apply {
            text = "Share a 4-digit room code to listen in sync with friends"
            textSize = 12f
            setTextColor(theme.mutedTextColor)
        })
        headerRow.addView(titleCol)
        root.addView(headerRow)

        val contentHolder = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        root.addView(contentHolder)

        var renderedActive = false
        var nameInputRef: EditText? = null
        var codeInputRef: EditText? = null

        fun renderBody(st: PartyRoomState) {
            contentHolder.removeAllViews()
            renderedActive = st.active

            if (!st.active) {
                val prefs = ctx.getSharedPreferences("nexplay_music_prefs", Context.MODE_PRIVATE)
                val savedNick = prefs.getString("party_nickname", "Aditya").orEmpty().ifBlank { "Friend" }

                val nameEt = EditText(ctx).apply {
                    hint = "Your name (shown to friends)"
                    setText(savedNick)
                    setTextColor(theme.primaryTextColor)
                    setHintTextColor(theme.mutedTextColor)
                    textSize = 14f
                    setPadding((14 * dp).toInt(), (11 * dp).toInt(), (14 * dp).toInt(), (11 * dp).toInt())
                    background = MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 14f, dp)
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = (12 * dp).toInt() }
                }
                nameInputRef = nameEt
                contentHolder.addView(nameEt)

                // Create Host Room Card
                val hostCard = LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding((16 * dp).toInt(), (15 * dp).toInt(), (16 * dp).toInt(), (15 * dp).toInt())
                    background = MusicThemeManager.cardDrawable(theme, 20f, dp, highlighted = true)
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = (12 * dp).toInt() }
                }
                hostCard.addView(TextView(ctx).apply {
                    text = "START A PARTY AS HOST"
                    textSize = 11f
                    letterSpacing = 0.08f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(theme.accentColor)
                })
                hostCard.addView(TextView(ctx).apply {
                    text = "Generates an instant 4-digit code. Your play, pause, seek & song changes sync live to friends."
                    textSize = 12.5f
                    setTextColor(theme.mutedTextColor)
                    setPadding(0, (4 * dp).toInt(), 0, (12 * dp).toInt())
                })
                hostCard.addView(TextView(ctx).apply {
                    text = "✦ Create 4-Digit Party Room"
                    gravity = Gravity.CENTER
                    textSize = 14f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(MusicThemeManager.ctaTextColor(theme))
                    background = MusicThemeManager.ctaDrawable(theme, 16f, dp)
                    setPadding((14 * dp).toInt(), (12 * dp).toInt(), (14 * dp).toInt(), (12 * dp).toInt())
                    setOnClickListener {
                        MusicHaptics.confirm(it)
                        val nick = nameEt.text?.toString().orEmpty().trim().ifBlank { "Host" }
                        prefs.edit().putString("party_nickname", nick).apply()
                        val code = PartyRoomManager.createParty(ctx, nick)
                        Toast.makeText(ctx, "Party Created! Share Code: $code", Toast.LENGTH_LONG).show()
                    }
                })
                contentHolder.addView(hostCard)

                // Join Party Card
                val joinCard = LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding((16 * dp).toInt(), (15 * dp).toInt(), (16 * dp).toInt(), (15 * dp).toInt())
                    background = MusicThemeManager.cardDrawable(theme, 20f, dp)
                }
                joinCard.addView(TextView(ctx).apply {
                    text = "JOIN A FRIEND'S PARTY"
                    textSize = 11f
                    letterSpacing = 0.08f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(theme.primaryTextColor)
                })
                joinCard.addView(TextView(ctx).apply {
                    text = "Enter the 4-digit numeric code shared by your friend"
                    textSize = 12f
                    setTextColor(theme.mutedTextColor)
                    setPadding(0, (3 * dp).toInt(), 0, (10 * dp).toInt())
                })

                val joinRow = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                val codeEt = EditText(ctx).apply {
                    hint = "4829"
                    inputType = InputType.TYPE_CLASS_NUMBER
                    filters = arrayOf(InputFilter.LengthFilter(4))
                    gravity = Gravity.CENTER
                    letterSpacing = 0.25f
                    textSize = 20f
                    typeface = Typeface.MONOSPACE
                    setTypeface(typeface, Typeface.BOLD)
                    setTextColor(theme.primaryTextColor)
                    setHintTextColor(ColorUtils.setAlphaComponent(theme.mutedTextColor, 140))
                    setPadding((12 * dp).toInt(), (10 * dp).toInt(), (12 * dp).toInt(), (10 * dp).toInt())
                    background = MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 14f, dp)
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.1f).apply {
                        marginEnd = (10 * dp).toInt()
                    }
                }
                codeInputRef = codeEt
                val joinBtn = TextView(ctx).apply {
                    text = "Join Room →"
                    gravity = Gravity.CENTER
                    textSize = 13.5f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(MusicThemeManager.ctaTextColor(theme))
                    background = MusicThemeManager.ctaDrawable(theme, 14f, dp)
                    setPadding((18 * dp).toInt(), (13 * dp).toInt(), (18 * dp).toInt(), (13 * dp).toInt())
                    setOnClickListener { btn ->
                        MusicHaptics.confirm(btn)
                        val nick = nameEt.text?.toString().orEmpty().trim().ifBlank { "Friend" }
                        prefs.edit().putString("party_nickname", nick).apply()
                        val code = codeEt.text?.toString().orEmpty().trim()
                        if (code.length != 4) {
                            Toast.makeText(ctx, "Enter 4 digits", Toast.LENGTH_SHORT).show()
                            return@setOnClickListener
                        }
                        isEnabled = false
                        text = "Joining..."
                        PartyRoomManager.joinParty(ctx, code, nick) { ok, msg ->
                            isEnabled = true
                            text = "Join Room →"
                            Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
                            if (ok) renderBody(PartyRoomManager.roomState.value)
                        }
                    }
                }
                joinRow.addView(codeEt)
                joinRow.addView(joinBtn)
                joinCard.addView(joinRow)
                contentHolder.addView(joinCard)
            } else {
                // Active Live Room View
                val codeBox = LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    setPadding((16 * dp).toInt(), (16 * dp).toInt(), (16 * dp).toInt(), (16 * dp).toInt())
                    background = MusicThemeManager.dotCardDrawable(theme, 20f, dp, highlighted = true)
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = (12 * dp).toInt() }
                }
                codeBox.addView(TextView(ctx).apply {
                    text = if (st.isHost) "HOSTING PARTY ROOM" else "LISTENING WITH ${st.hostName.uppercase()}"
                    textSize = 10.5f
                    letterSpacing = 0.1f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(theme.accentColor)
                })
                codeBox.addView(TextView(ctx).apply {
                    text = st.roomCode.toCharArray().joinToString("  ")
                    textSize = 34f
                    typeface = Typeface.MONOSPACE
                    setTypeface(typeface, Typeface.BOLD)
                    setTextColor(theme.primaryTextColor)
                    setPadding(0, (4 * dp).toInt(), 0, (4 * dp).toInt())
                })
                codeBox.addView(TextView(ctx).apply {
                    id = android.R.id.text1
                    text = st.statusText.ifBlank { "Room #${st.roomCode}" }
                    textSize = 12f
                    gravity = Gravity.CENTER
                    setTextColor(theme.mutedTextColor)
                })
                contentHolder.addView(codeBox)

                // Copy & Share Row
                val shareRow = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = (12 * dp).toInt() }
                }
                shareRow.addView(TextView(ctx).apply {
                    text = "⧉ Copy Code"
                    gravity = Gravity.CENTER
                    textSize = 13f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(theme.primaryTextColor)
                    background = MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 14f, dp)
                    setPadding((12 * dp).toInt(), (11 * dp).toInt(), (12 * dp).toInt(), (11 * dp).toInt())
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = (8 * dp).toInt()
                    }
                    setOnClickListener {
                        MusicHaptics.confirm(it)
                        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("DotMelo Party Code", st.roomCode))
                        Toast.makeText(ctx, "Party code ${st.roomCode} copied!", Toast.LENGTH_SHORT).show()
                    }
                })
                shareRow.addView(TextView(ctx).apply {
                    text = "↗ Share Invite"
                    gravity = Gravity.CENTER
                    textSize = 13f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(MusicThemeManager.ctaTextColor(theme))
                    background = MusicThemeManager.ctaDrawable(theme, 14f, dp)
                    setPadding((12 * dp).toInt(), (11 * dp).toInt(), (12 * dp).toInt(), (11 * dp).toInt())
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    setOnClickListener {
                        MusicHaptics.confirm(it)
                        val songBit = st.syncedTrackTitle.takeIf { s -> s.isNotBlank() }?.let { " — Listening to $it" }.orEmpty()
                        val inviteUrl = PartyRoomManager.shareInviteUrl(st.roomCode)
                        val msg = "Join my DotMelo Listening Party$songBit!\nTap to open directly in DotMelo App or Browser:\n$inviteUrl\n\nRoom Code: ${st.roomCode}"
                        val intent = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT, msg)
                        }
                        ctx.startActivity(Intent.createChooser(intent, "Invite Friends to Party"))
                    }
                })
                contentHolder.addView(shareRow)

                // Party Status Row + Member Count + Suggest/Filter Info
                val djRow = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding((12 * dp).toInt(), (8 * dp).toInt(), (12 * dp).toInt(), (8 * dp).toInt())
                    background = MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 14f, dp)
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = (10 * dp).toInt() }
                }
                val memberText = TextView(ctx).apply {
                    id = android.R.id.summary
                    text = "${st.membersSeen.size} online • ${if (st.isHost) "Host Approval Filter Active" else "Synced to ${st.hostName.ifBlank { "Host" }}"}"
                    textSize = 11.5f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(theme.primaryTextColor)
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                }
                djRow.addView(memberText)
                if (st.isHost) {
                    djRow.addView(TextView(ctx).apply {
                        text = "✓ Host Approval ON"
                        textSize = 10.5f
                        setTypeface(null, Typeface.BOLD)
                        setTextColor(MusicThemeManager.ctaTextColor(theme))
                        background = MusicThemeManager.ctaDrawable(theme, 12f, dp)
                        setPadding((10 * dp).toInt(), (5 * dp).toInt(), (10 * dp).toInt(), (5 * dp).toInt())
                    })
                } else {
                    val suggestBtn = TextView(ctx).apply {
                        text = "♪ Suggest Current"
                        textSize = 11f
                        setTypeface(null, Typeface.BOLD)
                        setTextColor(theme.accentColor)
                        background = MusicThemeManager.pillDrawable(ColorUtils.setAlphaComponent(theme.accentColor, 28), ColorUtils.setAlphaComponent(theme.accentColor, 140), 12f, dp)
                        setPadding((10 * dp).toInt(), (5 * dp).toInt(), (10 * dp).toInt(), (5 * dp).toInt())
                        setOnClickListener {
                            MusicHaptics.confirm(it)
                            val curTr = MusicPlayerController.state.value.currentTrack
                            if (curTr != null) {
                                PartyRoomManager.suggestOrPlayTrack(curTr)
                                Toast.makeText(ctx, "Sent '${curTr.title}' for Host approval!", Toast.LENGTH_SHORT).show()
                            } else {
                                Toast.makeText(ctx, "Play or tap ⋮ on any song to suggest", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                    djRow.addView(suggestBtn)
                }
                contentHolder.addView(djRow)

                // Host-Only Pending Song Suggestions Approval Filter Queue
                if (st.isHost) {
                    val pendingContainer = LinearLayout(ctx).apply {
                        id = android.R.id.list
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { bottomMargin = (10 * dp).toInt() }
                    }
                    contentHolder.addView(pendingContainer)
                    fun populatePending(reqs: List<PartySongRequest>) {
                        pendingContainer.removeAllViews()
                        pendingContainer.tag = reqs.map { it.id }
                        val headerTv = TextView(ctx).apply {
                            text = if (reqs.isEmpty()) {
                                "SONG REQUESTS FILTER (0 PENDING)"
                            } else {
                                "PENDING SONG REQUESTS (${reqs.size}) — TAP TO APPROVE"
                            }
                            textSize = 10f
                            letterSpacing = 0.08f
                            setTypeface(null, Typeface.BOLD)
                            setTextColor(if (reqs.isEmpty()) theme.mutedTextColor else theme.accentColor)
                            setPadding(0, (2 * dp).toInt(), 0, (6 * dp).toInt())
                        }
                        pendingContainer.addView(headerTv)
                        if (reqs.isEmpty()) {
                            pendingContainer.addView(TextView(ctx).apply {
                                text = "Guests can suggest songs from Search, Player (⋮), or Website — only songs you approve will play."
                                textSize = 11.5f
                                setTextColor(theme.mutedTextColor)
                                background = MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 14f, dp)
                                setPadding((12 * dp).toInt(), (9 * dp).toInt(), (12 * dp).toInt(), (9 * dp).toInt())
                            })
                        } else {
                            reqs.forEach { req ->
                                val card = LinearLayout(ctx).apply {
                                    orientation = LinearLayout.HORIZONTAL
                                    gravity = Gravity.CENTER_VERTICAL
                                    background = MusicThemeManager.cardDrawable(theme, 14f, dp)
                                    setPadding((11 * dp).toInt(), (9 * dp).toInt(), (11 * dp).toInt(), (9 * dp).toInt())
                                    layoutParams = LinearLayout.LayoutParams(
                                        LinearLayout.LayoutParams.MATCH_PARENT,
                                        LinearLayout.LayoutParams.WRAP_CONTENT
                                    ).apply { bottomMargin = (6 * dp).toInt() }
                                }
                                val metaCol = LinearLayout(ctx).apply {
                                    orientation = LinearLayout.VERTICAL
                                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                                        marginEnd = (8 * dp).toInt()
                                    }
                                }
                                metaCol.addView(TextView(ctx).apply {
                                    text = req.track.title
                                    textSize = 13f
                                    setTypeface(null, Typeface.BOLD)
                                    setTextColor(theme.primaryTextColor)
                                    maxLines = 1
                                    ellipsize = android.text.TextUtils.TruncateAt.END
                                })
                                metaCol.addView(TextView(ctx).apply {
                                    text = "${req.track.artist} • Suggested by ${req.sender}"
                                    textSize = 11f
                                    setTextColor(theme.mutedTextColor)
                                    maxLines = 1
                                    ellipsize = android.text.TextUtils.TruncateAt.END
                                })
                                card.addView(metaCol)
                                card.addView(TextView(ctx).apply {
                                    text = "✓ Approve"
                                    textSize = 11f
                                    setTypeface(null, Typeface.BOLD)
                                    setTextColor(MusicThemeManager.ctaTextColor(theme))
                                    background = MusicThemeManager.ctaDrawable(theme, 11f, dp)
                                    setPadding((10 * dp).toInt(), (6 * dp).toInt(), (10 * dp).toInt(), (6 * dp).toInt())
                                    layoutParams = LinearLayout.LayoutParams(
                                        LinearLayout.LayoutParams.WRAP_CONTENT,
                                        LinearLayout.LayoutParams.WRAP_CONTENT
                                    ).apply { marginEnd = (6 * dp).toInt() }
                                    setOnClickListener {
                                        MusicHaptics.confirm(it)
                                        PartyRoomManager.approveRequest(req.id)
                                    }
                                })
                                card.addView(TextView(ctx).apply {
                                    text = "✕"
                                    textSize = 12f
                                    setTypeface(null, Typeface.BOLD)
                                    setTextColor(Color.parseColor("#EF4444"))
                                    background = MusicThemeManager.pillDrawable(
                                        Color.parseColor("#24EF4444"),
                                        Color.parseColor("#EF4444"),
                                        11f,
                                        dp
                                    )
                                    setPadding((10 * dp).toInt(), (6 * dp).toInt(), (10 * dp).toInt(), (6 * dp).toInt())
                                    setOnClickListener {
                                        MusicHaptics.tick(it)
                                        PartyRoomManager.rejectRequest(req.id)
                                    }
                                })
                                pendingContainer.addView(card)
                            }
                        }
                    }
                    populatePending(st.pendingRequests)
                }

                // Quick Live Reactions Bar
                val reactRow = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = (8 * dp).toInt() }
                }
                listOf("🔥", "❤️", "🎧", "💃", "✨").forEachIndexed { idx, emoji ->
                    reactRow.addView(TextView(ctx).apply {
                        text = emoji
                        textSize = 20f
                        gravity = Gravity.CENTER
                        background = MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 16f, dp)
                        setPadding((12 * dp).toInt(), (8 * dp).toInt(), (12 * dp).toInt(), (8 * dp).toInt())
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                            if (idx < 4) marginEnd = (6 * dp).toInt()
                        }
                        setOnClickListener {
                            MusicHaptics.click(it)
                            PartyRoomManager.sendReaction(emoji)
                        }
                    })
                }
                contentHolder.addView(reactRow)

                // Live Party Chat Input
                val chatRow = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = (10 * dp).toInt() }
                }
                val chatEt = EditText(ctx).apply {
                    hint = "Send message to party..."
                    maxLines = 1
                    textSize = 13f
                    setTextColor(theme.primaryTextColor)
                    setHintTextColor(theme.mutedTextColor)
                    setPadding((12 * dp).toInt(), (9 * dp).toInt(), (12 * dp).toInt(), (9 * dp).toInt())
                    background = MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 14f, dp)
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = (8 * dp).toInt()
                    }
                }
                val sendChatBtn = TextView(ctx).apply {
                    text = "Send"
                    textSize = 12.5f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(MusicThemeManager.ctaTextColor(theme))
                    background = MusicThemeManager.ctaDrawable(theme, 14f, dp)
                    setPadding((14 * dp).toInt(), (10 * dp).toInt(), (14 * dp).toInt(), (10 * dp).toInt())
                    setOnClickListener {
                        MusicHaptics.confirm(it)
                        val msg = chatEt.text?.toString().orEmpty().trim()
                        if (msg.isNotBlank()) {
                            PartyRoomManager.sendReaction(msg)
                            chatEt.setText("")
                        }
                    }
                }
                chatRow.addView(chatEt)
                chatRow.addView(sendChatBtn)
                contentHolder.addView(chatRow)

                // Live activity / reactions feed
                val feedTv = TextView(ctx).apply {
                    id = android.R.id.text2
                    val feedText = if (st.reactions.isEmpty()) {
                        "Tap an emoji above to react live with friends in #${st.roomCode}"
                    } else {
                        st.reactions.take(5).joinToString("\n") { "${it.sender}: ${it.text}" }
                    }
                    text = feedText
                    textSize = 12f
                    setTextColor(theme.mutedTextColor)
                    background = MusicThemeManager.pillDrawable(theme.elevatedColor, theme.strokeColor, 14f, dp)
                    setPadding((12 * dp).toInt(), (10 * dp).toInt(), (12 * dp).toInt(), (10 * dp).toInt())
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = (12 * dp).toInt() }
                }
                contentHolder.addView(feedTv)

                // Leave / End Party
                contentHolder.addView(TextView(ctx).apply {
                    text = if (st.isHost) "End Party Room" else "Leave Party"
                    gravity = Gravity.CENTER
                    textSize = 13.5f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(Color.parseColor("#EF4444"))
                    background = MusicThemeManager.pillDrawable(
                        Color.parseColor("#24EF4444"),
                        Color.parseColor("#EF4444"),
                        14f,
                        dp
                    )
                    setPadding((14 * dp).toInt(), (12 * dp).toInt(), (14 * dp).toInt(), (12 * dp).toInt())
                    setOnClickListener {
                        MusicHaptics.confirm(it)
                        PartyRoomManager.leaveParty()
                        Toast.makeText(ctx, "Party disconnected", Toast.LENGTH_SHORT).show()
                        dialog.dismiss()
                    }
                })
            }
        }

        renderBody(PartyRoomManager.roomState.value)

        val job = owner.lifecycleScope.launch {
            PartyRoomManager.roomState.collectLatest { st ->
                if (!dialog.isShowing) return@collectLatest
                if (st.active != renderedActive) {
                    renderBody(st)
                } else if (st.active) {
                    contentHolder.findViewById<TextView>(android.R.id.text1)?.text =
                        st.statusText.ifBlank { "Room #${st.roomCode}" }
                    contentHolder.findViewById<TextView>(android.R.id.summary)?.text =
                        "${st.membersSeen.size} online • ${if (st.isHost) "Host Approval Filter Active" else "Synced to ${st.hostName.ifBlank { "Host" }}"}"
                    contentHolder.findViewById<TextView>(android.R.id.text2)?.text = if (st.reactions.isEmpty()) {
                        "Tap an emoji above to react live with friends in #${st.roomCode}"
                    } else {
                        st.reactions.take(5).joinToString("\n") { "${it.sender}: ${it.text}" }
                    }
                    val pendingContainer = contentHolder.findViewById<LinearLayout>(android.R.id.list)
                    val curIds = st.pendingRequests.map { it.id }
                    if (st.isHost && pendingContainer != null && pendingContainer.tag != curIds) {
                        renderBody(st)
                    }
                }
            }
        }

        dialog.setOnDismissListener { job.cancel() }
        dialog.setContentView(root)
        dialog.setOnShowListener {
            dialog.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
                ?.setBackgroundColor(Color.TRANSPARENT)
        }
        dialog.show()
    }
}
