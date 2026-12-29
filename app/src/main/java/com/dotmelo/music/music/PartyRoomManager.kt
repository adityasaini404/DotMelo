package com.dotmelo.music.music

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.dotmelo.music.utils.NetClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.io.File
import java.util.Collections
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs
import kotlin.random.Random

data class PartyReactionEvent(
    val id: String,
    val sender: String,
    val text: String,
    val tsMs: Long,
    val isMine: Boolean = false,
    val kind: String = "chat", // "chat" | "voice" | "system"
    val voiceUrl: String = "",
    val voiceB64: String = "",
    val voiceMime: String = "audio/mp4",
    val voiceDurSec: Int = 0
)

data class PartySongRequest(
    val id: String,
    val sender: String,
    val track: MusicTrack,
    val tsMs: Long
)

data class PartyRoomState(
    val active: Boolean = false,
    val roomCode: String = "",
    val isHost: Boolean = false,
    val djOpen: Boolean = false,
    val voiceEnabled: Boolean = false,
    val voiceAutoPlay: Boolean = true,
    val activeVoiceSender: String = "",
    val memberName: String = "You",
    val hostName: String = "",
    val connected: Boolean = false,
    val syncedTrackTitle: String = "",
    val syncedArtist: String = "",
    val syncedTrackImg: String = "",
    val syncedIsPlaying: Boolean = false,
    val statusText: String = "",
    val reactions: List<PartyReactionEvent> = emptyList(),
    val membersSeen: Set<String> = emptySet(),
    val pendingRequests: List<PartySongRequest> = emptyList()
)

/**
 * Real-time 4-digit code Listening Party engine powered by OkHttp WebSockets + HTTP pub/sub (`ntfy.sh`).
 * Syncs tracks, playback state, seek timestamp, mandatory Host song suggestion approval,
 * Host-controlled Voice Chat (while ducking music instead of pausing), and enhanced live chat.
 */
object PartyRoomManager {

    private const val TOPIC_PREFIX = "dotmelo_party_v1_"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private val devicePeerId = UUID.randomUUID().toString().take(8)
    private val remoteSyncToken = AtomicLong(0L)

    private val _roomState = MutableStateFlow(PartyRoomState())
    val roomState: StateFlow<PartyRoomState> = _roomState.asStateFlow()

    private var appContext: Context? = null
    private var webSocket: WebSocket? = null
    private var hostHeartbeatJob: Job? = null
    private var guestPollJob: Job? = null
    private var lastSentSeq: Long = 0L
    private var lastAppliedSeq: Long = 0L
    private var activeRoomEpoch: Long = 0L
    private var lastBroadcastKey: String = ""
    private var lastBroadcastAtMs: Long = 0L
    private val seenEventIds: MutableSet<String> = Collections.synchronizedSet(HashSet())

    // In-flight resolution guard so heartbeat bursts NEVER cancel an active track resolve for the same song
    @Volatile
    private var resolvingTrackSignature: String = ""
    @Volatile
    private var pendingSyncTargetPosMs: Long = 0L
    @Volatile
    private var pendingSyncShouldPlay: Boolean = false

    private var voicePlayer: ExoPlayer? = null

    private fun topicForCode(code: String): String = "${TOPIC_PREFIX}${code.trim()}"

    fun generateFourDigitCode(): String = Random.nextInt(1000, 10000).toString()

    fun shareInviteUrl(code: String): String =
        "https://adityasaini404.github.io/DotMelo/player.html?party=${code.trim()}"

    fun canGuestUseVoiceChat(state: PartyRoomState): Boolean =
        state.active && (state.isHost || state.voiceEnabled)

    fun formatVoiceDuration(sec: Int): String {
        val clean = sec.coerceAtLeast(1)
        val m = clean / 60
        val s = clean % 60
        return "$m:${s.toString().padStart(2, '0')}"
    }

    fun createParty(context: Context, hostNickname: String = "Host"): String {
        val app = context.applicationContext
        appContext = app
        leaveParty(silent = true)

        val cleanName = hostNickname.trim().ifBlank { "Host" }.take(18)
        val code = generateFourDigitCode()
        activeRoomEpoch = System.currentTimeMillis()
        lastSentSeq = 0L
        lastAppliedSeq = 0L
        lastBroadcastKey = ""
        resolvingTrackSignature = ""
        seenEventIds.clear()

        val curPb = MusicPlayerController.state.value
        val curTr = curPb.currentTrack
        _roomState.value = PartyRoomState(
            active = true,
            roomCode = code,
            isHost = true,
            djOpen = false,
            voiceEnabled = false,
            voiceAutoPlay = true,
            memberName = cleanName,
            hostName = cleanName,
            connected = false,
            syncedTrackTitle = curTr?.title.orEmpty(),
            syncedArtist = curTr?.artist.orEmpty(),
            syncedTrackImg = curTr?.imageUrl.orEmpty(),
            syncedIsPlaying = curPb.isPlaying,
            statusText = if (curTr != null) "Starting room #$code • ${curTr.title}" else "Starting room #$code...",
            membersSeen = setOf(cleanName)
        )

        connectWebSocket(code, since = "5s")
        broadcastHostState(force = true)
        startHostHeartbeat()
        return code
    }

    fun joinParty(
        context: Context,
        rawCode: String,
        nickname: String = "Friend",
        onResult: ((Boolean, String) -> Unit)? = null
    ) {
        val code = rawCode.filter { it.isDigit() }
        if (code.length != 4) {
            onResult?.invoke(false, "Enter a valid 4-digit Party code")
            return
        }
        val app = context.applicationContext
        appContext = app
        leaveParty(silent = true)

        val cleanName = nickname.trim().ifBlank { "Friend" }.take(18)
        lastAppliedSeq = 0L
        activeRoomEpoch = 0L
        resolvingTrackSignature = ""
        seenEventIds.clear()
        _roomState.value = PartyRoomState(
            active = true,
            roomCode = code,
            isHost = false,
            memberName = cleanName,
            connected = false,
            statusText = "Joining room #$code...",
            membersSeen = setOf(cleanName)
        )

        scope.launch {
            val found = pollLatestSnapshot(code)
            connectWebSocket(code, since = "15s")
            publishReactionPayload(code, cleanName, "joined the party 🎧", kind = "system")
            startGuestBackupPoll(code)
            mainHandler.post {
                if (found) {
                    onResult?.invoke(true, "Joined Party #$code! Syncing track...")
                } else {
                    _roomState.value = _roomState.value.copy(
                        statusText = "Connected to #$code • Waiting for host song..."
                    )
                    onResult?.invoke(true, "Connected to Party #$code!")
                }
            }
        }
    }

    fun resyncNow(context: Context, onDone: ((Boolean) -> Unit)? = null) {
        val st = _roomState.value
        if (!st.active || st.roomCode.length != 4 || st.isHost) {
            onDone?.invoke(false)
            return
        }
        appContext = context.applicationContext
        lastAppliedSeq = 0L
        resolvingTrackSignature = ""
        scope.launch {
            val found = pollLatestSnapshot(st.roomCode)
            publishReactionPayload(st.roomCode, st.memberName, "joined & synced 🎧", kind = "system")
            mainHandler.post { onDone?.invoke(found) }
        }
    }

    fun leaveParty(silent: Boolean = false) {
        val cur = _roomState.value
        if (cur.active && !silent) {
            val msg = if (cur.isHost) "ended the party" else "left the party"
            scope.launch {
                publishReactionPayload(cur.roomCode, cur.memberName, msg, kind = "system")
            }
        }
        remoteSyncToken.incrementAndGet()
        resolvingTrackSignature = ""
        hostHeartbeatJob?.cancel()
        hostHeartbeatJob = null
        guestPollJob?.cancel()
        guestPollJob = null
        runCatching { webSocket?.close(1000, "leave") }
        webSocket = null
        stopVoicePlayback()
        lastAppliedSeq = 0L
        activeRoomEpoch = 0L
        _roomState.value = PartyRoomState()
    }

    fun toggleDjOpen(open: Boolean) {
        val st = _roomState.value
        if (!st.active || !st.isHost) return
        _roomState.value = st.copy(djOpen = open)
        broadcastHostState(force = true)
    }

    fun toggleVoiceEnabled(enabled: Boolean) {
        val st = _roomState.value
        if (!st.active || !st.isHost) return
        _roomState.value = st.copy(voiceEnabled = enabled)
        scope.launch {
            publishReactionPayload(
                st.roomCode,
                st.memberName,
                if (enabled) "enabled Live Voice Chat 🎙️" else "turned off Live Voice Chat 🔒",
                kind = "system"
            )
        }
        broadcastHostState(force = true)
    }

    fun toggleVoiceAutoPlay(enabled: Boolean) {
        val st = _roomState.value
        if (!st.active) return
        _roomState.value = st.copy(voiceAutoPlay = enabled)
    }

    fun sendReaction(emojiOrText: String) {
        val st = _roomState.value
        if (!st.active || st.roomCode.length != 4) return
        val clean = emojiOrText.trim().take(180)
        if (clean.isBlank()) return
        scope.launch {
            publishReactionPayload(st.roomCode, st.memberName, clean, kind = "chat")
        }
    }

    fun sendVoiceClip(audioFile: File, durationSec: Int, onDone: ((Boolean, String) -> Unit)? = null) {
        val st = _roomState.value
        if (!st.active || st.roomCode.length != 4) {
            onDone?.invoke(false, "Join a party first")
            return
        }
        if (!canGuestUseVoiceChat(st)) {
            onDone?.invoke(false, "Host hasn't turned on Voice Chat yet")
            return
        }
        val cleanDur = durationSec.coerceIn(1, 15)
        scope.launch {
            val bytes = runCatching { audioFile.readBytes() }.getOrNull()
            runCatching { audioFile.delete() }
            if (bytes == null || bytes.size < 250) {
                mainHandler.post { onDone?.invoke(false, "Voice clip too short — hold & speak longer") }
                return@launch
            }
            val ok = if (bytes.size <= 22_000) {
                val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
                val obj = JSONObject().apply {
                    put("type", "voice")
                    put("room", st.roomCode)
                    put("senderId", devicePeerId)
                    put("sender", st.memberName)
                    put("durSec", cleanDur)
                    put("mime", "audio/mp4")
                    put("b64", b64)
                    put("sentAtMs", System.currentTimeMillis())
                }
                postTopicMessage(st.roomCode, obj.toString())
            } else {
                val uploadedUrl = uploadAttachment(st.roomCode, bytes, "voice_${System.currentTimeMillis()}.m4a")
                if (uploadedUrl.isNullOrBlank()) {
                    false
                } else {
                    val obj = JSONObject().apply {
                        put("type", "voice")
                        put("room", st.roomCode)
                        put("senderId", devicePeerId)
                        put("sender", st.memberName)
                        put("durSec", cleanDur)
                        put("mime", "audio/mp4")
                        put("url", uploadedUrl)
                        put("sentAtMs", System.currentTimeMillis())
                    }
                    postTopicMessage(st.roomCode, obj.toString())
                }
            }
            mainHandler.post {
                onDone?.invoke(ok, if (ok) "Voice sent" else "Voice upload failed — chat still works!")
            }
        }
    }

    @OptIn(UnstableApi::class)
    fun playVoiceMessage(event: PartyReactionEvent) {
        val ctx = appContext ?: return
        if (event.kind != "voice") return
        val hasB64 = event.voiceB64.isNotBlank()
        val hasUrl = event.voiceUrl.startsWith("http", true)
        if (!hasB64 && !hasUrl) return

        scope.launch {
            val mediaUri: Uri? = if (hasB64) {
                runCatching {
                    val raw = Base64.decode(event.voiceB64, Base64.DEFAULT)
                    val ext = if (event.voiceMime.contains("webm", true)) "webm" else "m4a"
                    val outFile = File(ctx.cacheDir, "party_voice_${event.id.take(12)}.$ext")
                    outFile.writeBytes(raw)
                    Uri.fromFile(outFile)
                }.getOrNull()
            } else {
                Uri.parse(event.voiceUrl)
            }
            if (mediaUri == null) return@launch

            mainHandler.post {
                runCatching { voicePlayer?.stop() }
                MusicPlayerController.setVoiceDucking(true)
                _roomState.value = _roomState.value.copy(activeVoiceSender = event.sender)
                val vp = voicePlayer ?: ExoPlayer.Builder(ctx)
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(C.USAGE_MEDIA)
                            .setContentType(C.CONTENT_TYPE_SPEECH)
                            .build(),
                        false // NEVER steal audio focus from the background song!
                    )
                    .build()
                    .also { ep ->
                        ep.addListener(object : Player.Listener {
                            override fun onPlaybackStateChanged(playbackState: Int) {
                                if (playbackState == Player.STATE_ENDED || playbackState == Player.STATE_IDLE) {
                                    MusicPlayerController.setVoiceDucking(false)
                                    _roomState.value = _roomState.value.copy(activeVoiceSender = "")
                                }
                            }

                            override fun onPlayerError(error: PlaybackException) {
                                MusicPlayerController.setVoiceDucking(false)
                                _roomState.value = _roomState.value.copy(activeVoiceSender = "")
                            }
                        })
                        voicePlayer = ep
                    }
                vp.volume = 1f
                vp.setMediaItem(MediaItem.fromUri(mediaUri))
                vp.prepare()
                vp.play()
            }
        }
    }

    fun stopVoicePlayback() {
        mainHandler.post {
            runCatching {
                voicePlayer?.stop()
                voicePlayer?.release()
            }
            voicePlayer = null
            MusicPlayerController.setVoiceDucking(false)
            val cur = _roomState.value
            if (cur.activeVoiceSender.isNotBlank()) {
                _roomState.value = cur.copy(activeVoiceSender = "")
            }
        }
    }

    fun suggestOrPlayTrack(track: MusicTrack) {
        val st = _roomState.value
        val ctx = appContext ?: return
        if (!st.active || st.roomCode.length != 4) return
        if (st.isHost) {
            mainHandler.post { MusicPlayerController.playSingleTrack(ctx, track) }
            return
        }
        val payload = JSONObject().apply {
            put("type", "request")
            put("room", st.roomCode)
            put("senderId", devicePeerId)
            put("sender", st.memberName)
            put("sentAtMs", System.currentTimeMillis())
            put("track", encodeTrackJson(track))
        }
        scope.launch {
            postTopicMessage(st.roomCode, payload.toString())
            val localNote = PartyReactionEvent(
                id = "req_local_${System.currentTimeMillis()}",
                sender = st.memberName,
                text = "♪ Suggested '${track.title}' — awaiting Host approval",
                tsMs = System.currentTimeMillis(),
                isMine = true,
                kind = "system"
            )
            val cur = _roomState.value
            _roomState.value = cur.copy(reactions = (listOf(localNote) + cur.reactions).take(40))
        }
    }

    fun enqueuePendingRequest(
        current: List<PartySongRequest>,
        incoming: PartySongRequest
    ): List<PartySongRequest> {
        val dup = current.any {
            it.id == incoming.id ||
                (it.track.title.equals(incoming.track.title, true) &&
                    it.sender.equals(incoming.sender, true))
        }
        if (dup) return current
        return (current + incoming).takeLast(20)
    }

    fun approveRequest(requestId: String) {
        val st = _roomState.value
        val ctx = appContext ?: return
        if (!st.active || !st.isHost) return
        val req = st.pendingRequests.firstOrNull { it.id == requestId } ?: return
        _roomState.value = st.copy(
            pendingRequests = st.pendingRequests.filterNot { it.id == requestId }
        )
        scope.launch {
            val resolved = resolveTrackGuaranteed(req.track)
            publishReactionPayload(
                st.roomCode,
                st.memberName,
                "✓ Approved '${resolved.title}' (by ${req.sender})",
                kind = "system"
            )
            mainHandler.post {
                Toast.makeText(ctx, "Approved & playing '${resolved.title}'", Toast.LENGTH_SHORT).show()
                MusicPlayerController.playSingleTrack(ctx, resolved)
            }
        }
    }

    fun rejectRequest(requestId: String) {
        val st = _roomState.value
        if (!st.active || !st.isHost) return
        val req = st.pendingRequests.firstOrNull { it.id == requestId } ?: return
        _roomState.value = st.copy(
            pendingRequests = st.pendingRequests.filterNot { it.id == requestId }
        )
        appContext?.let { ctx ->
            mainHandler.post {
                Toast.makeText(ctx, "Declined '${req.track.title}'", Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun onHostPlaybackChanged(force: Boolean = false) {
        val st = _roomState.value
        if (!st.active || !st.isHost) return
        broadcastHostState(force = force)
    }

    private fun startHostHeartbeat() {
        hostHeartbeatJob?.cancel()
        hostHeartbeatJob = scope.launch {
            while (_roomState.value.active && _roomState.value.isHost) {
                delay(4_500L)
                if (MusicPlayerController.state.value.currentTrack != null) {
                    broadcastHostState(force = false)
                }
            }
        }
    }

    private fun startGuestBackupPoll(code: String) {
        guestPollJob?.cancel()
        guestPollJob = scope.launch {
            while (_roomState.value.active && !_roomState.value.isHost && _roomState.value.roomCode == code) {
                delay(4_500L)
                val st = _roomState.value
                if (!st.connected || st.syncedTrackTitle.isBlank()) {
                    pollLatestSnapshot(code)
                }
            }
        }
    }

    private fun encodeTrackJson(tr: MusicTrack): JSONObject {
        val directStream = tr.bestPlayableUrl().takeIf {
            it.startsWith("http", true) && !tr.id.startsWith("yt_") && !it.contains("googlevideo.com", true)
        }.orEmpty()
        return JSONObject().apply {
            put("id", tr.id)
            put("title", tr.title)
            put("artist", tr.artist)
            put("album", tr.album)
            put("dur", tr.durationSec)
            put("img", tr.imageUrl)
            put("yt", tr.youtubeUrl)
            put("url", directStream)
            put("stag", tr.sourceTag)
        }
    }

    private fun broadcastHostState(force: Boolean) {
        val st = _roomState.value
        if (!st.active || !st.isHost || st.roomCode.length != 4) return
        val pb = MusicPlayerController.state.value
        val tr = pb.currentTrack
        val key = "${tr?.id.orEmpty()}|${pb.isPlaying}|${pb.positionMs / 2000L}|${st.voiceEnabled}|${tr?.bestPlayableUrl().orEmpty().take(32)}"
        val now = System.currentTimeMillis()
        if (!force && key == lastBroadcastKey && now - lastBroadcastAtMs < 4_000L) return
        lastBroadcastKey = key
        lastBroadcastAtMs = now
        val nextSeq = maxOf(now, lastSentSeq + 1L)
        lastSentSeq = nextSeq

        val payload = JSONObject().apply {
            put("type", "state")
            put("room", st.roomCode)
            put("epoch", activeRoomEpoch)
            put("senderId", devicePeerId)
            put("hostName", st.hostName.ifBlank { st.memberName })
            put("djOpen", st.djOpen)
            put("voiceEnabled", st.voiceEnabled)
            put("seq", nextSeq)
            put("isPlaying", pb.isPlaying)
            put("posMs", pb.positionMs)
            put("sentAtMs", now)
            if (tr != null) {
                put("track", encodeTrackJson(tr))
            }
        }
        scope.launch {
            val ok = postTopicMessage(st.roomCode, payload.toString())
            if (ok) {
                _roomState.value = _roomState.value.copy(
                    connected = true,
                    syncedTrackTitle = tr?.title.orEmpty(),
                    syncedArtist = tr?.artist.orEmpty(),
                    syncedTrackImg = tr?.imageUrl.orEmpty(),
                    syncedIsPlaying = pb.isPlaying,
                    statusText = if (tr != null) "Live #${st.roomCode} • ${tr.title}" else "Live #${st.roomCode} • Pick a song to play"
                )
            }
        }
    }

    private fun connectWebSocket(code: String, since: String = "15s") {
        val url = "wss://ntfy.sh/${topicForCode(code)}/ws?since=$since"
        val req = Request.Builder().url(url).build()
        webSocket = NetClient.httpClient.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(ws: WebSocket, response: Response) {
                _roomState.value = _roomState.value.copy(
                    connected = true,
                    statusText = if (_roomState.value.isHost) {
                        "Live #$code • Share invite link with friends"
                    } else if (_roomState.value.syncedTrackTitle.isNotBlank()) {
                        "Listening with ${_roomState.value.hostName} • ${_roomState.value.syncedTrackTitle}"
                    } else {
                        "Synced to Party #$code"
                    }
                )
            }

            override fun onMessage(ws: WebSocket, text: String) {
                val (parsedState, handled) = parseAndApplyNonStateLine(text)
                if (!handled && parsedState != null) {
                    applyParsedStatePacket(parsedState)
                }
            }

            override fun onClosed(ws: WebSocket, codeClose: Int, reason: String) {
                if (_roomState.value.active && _roomState.value.roomCode == code) {
                    _roomState.value = _roomState.value.copy(connected = false)
                }
            }

            override fun onFailure(ws: WebSocket, t: Throwable, response: Response?) {
                val cur = _roomState.value
                if (cur.active && cur.roomCode == code) {
                    _roomState.value = cur.copy(connected = false)
                    scope.launch {
                        delay(3500L)
                        if (_roomState.value.active && _roomState.value.roomCode == code) {
                            connectWebSocket(code, since = "15s")
                        }
                    }
                }
            }
        })
    }

    private fun pollLatestSnapshot(code: String): Boolean {
        return runCatching {
            val url = "https://ntfy.sh/${topicForCode(code)}/json?poll=1&since=20m"
            val req = Request.Builder().url(url).build()
            val body = NetClient.httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching false
                resp.body?.string().orEmpty()
            }
            var newestState: JSONObject? = null
            var newestSeq = 0L
            for (line in body.lines()) {
                if (line.isBlank()) continue
                val (stateObj, _) = parseAndApplyNonStateLine(line, silentToast = true)
                if (stateObj != null) {
                    val seq = stateObj.optLong("seq", stateObj.optLong("sentAtMs", 0L))
                    if (seq >= newestSeq) {
                        newestSeq = seq
                        newestState = stateObj
                    }
                }
            }
            if (newestState != null) {
                applyParsedStatePacket(newestState)
                true
            } else {
                false
            }
        }.getOrDefault(false)
    }

    private fun parseAndApplyNonStateLine(line: String, silentToast: Boolean = false): Pair<JSONObject?, Boolean> {
        val outer = runCatching { JSONObject(line) }.getOrNull() ?: return null to true
        if (outer.optString("event") != "message") return null to true
        val evId = outer.optString("id")
        if (evId.isNotBlank() && !seenEventIds.add(evId)) return null to true
        val msgStr = outer.optString("message").trim()
        if (!msgStr.startsWith("{")) return null to true
        val payload = runCatching { JSONObject(msgStr) }.getOrNull() ?: return null to true
        val cur = _roomState.value
        if (!cur.active || payload.optString("room") != cur.roomCode) return null to true

        val senderId = payload.optString("senderId")
        val type = payload.optString("type")
        val isMine = senderId == devicePeerId

        if (type == "reaction") {
            val senderName = payload.optString("sender", "Friend").ifBlank { "Friend" }
            val text = payload.optString("text")
            val kind = payload.optString("kind", if (text.contains("joined", true) || text.contains("left", true) || text.contains("ended", true) || text.startsWith("✓")) "system" else "chat")
            val ts = payload.optLong("sentAtMs", System.currentTimeMillis())
            val ev = PartyReactionEvent(
                id = evId.ifBlank { "${ts}_$senderId" },
                sender = senderName,
                text = text,
                tsMs = ts,
                isMine = isMine,
                kind = kind
            )
            val newReactions = (listOf(ev) + cur.reactions).distinctBy { it.id }.take(40)
            val newMembers = cur.membersSeen + senderName
            _roomState.value = cur.copy(reactions = newReactions, membersSeen = newMembers)
            if (cur.isHost && !isMine && text.contains("joined", ignoreCase = true)) {
                broadcastHostState(force = true)
            }
            if (!silentToast && !isMine && text.isNotBlank()) {
                mainHandler.post {
                    appContext?.let { ctx ->
                        Toast.makeText(ctx, "$senderName: $text", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            return null to true
        }

        if (type == "voice") {
            val senderName = payload.optString("sender", "Friend").ifBlank { "Friend" }
            val durSec = payload.optInt("durSec", 2).coerceIn(1, 30)
            val b64 = payload.optString("b64")
            val vUrl = payload.optString("url")
            val mime = payload.optString("mime", "audio/mp4")
            val ts = payload.optLong("sentAtMs", System.currentTimeMillis())
            val ev = PartyReactionEvent(
                id = evId.ifBlank { "v_${ts}_$senderId" },
                sender = senderName,
                text = "🎙️ Voice (${formatVoiceDuration(durSec)})",
                tsMs = ts,
                isMine = isMine,
                kind = "voice",
                voiceUrl = vUrl,
                voiceB64 = b64,
                voiceMime = mime,
                voiceDurSec = durSec
            )
            val newReactions = (listOf(ev) + cur.reactions).distinctBy { it.id }.take(40)
            _roomState.value = cur.copy(reactions = newReactions, membersSeen = cur.membersSeen + senderName)
            if (!silentToast && !isMine && cur.voiceAutoPlay) {
                playVoiceMessage(ev)
            }
            return null to true
        }

        if (type == "request") {
            val senderName = payload.optString("sender", "Friend").ifBlank { "Friend" }
            val trJson = payload.optJSONObject("track") ?: return null to true
            val ts = payload.optLong("sentAtMs", System.currentTimeMillis())
            val reqTrack = decodeTrackJson(trJson)
            if (cur.isHost && !isMine) {
                val reqObj = PartySongRequest(
                    id = evId.ifBlank { "${ts}_$senderId" },
                    sender = senderName,
                    track = reqTrack,
                    tsMs = ts
                )
                val updatedPending = enqueuePendingRequest(cur.pendingRequests, reqObj)
                _roomState.value = cur.copy(
                    pendingRequests = updatedPending,
                    membersSeen = cur.membersSeen + senderName
                )
                if (!silentToast) {
                    mainHandler.post {
                        appContext?.let { ctx ->
                            Toast.makeText(
                                ctx,
                                "🎵 $senderName suggested '${reqTrack.title}' — Tap Party to Approve",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                }
            }
            return null to true
        }

        if (type == "state") {
            if (cur.isHost || isMine) return null to true
            return payload to false
        }
        return null to true
    }

    private fun decodeTrackJson(trackJson: JSONObject): MusicTrack {
        val rawId = trackJson.optString("id")
        val rawYt = trackJson.optString("yt")
        val normalizedYt = rawYt.ifBlank {
            if (rawId.startsWith("yt_") && rawId.length > 3) {
                "https://www.youtube.com/watch?v=${rawId.removePrefix("yt_")}"
            } else ""
        }
        val streamUrl = trackJson.optString("url")
        return MusicTrack(
            id = rawId.ifBlank { "party_${trackJson.optString("title").hashCode()}" },
            title = trackJson.optString("title"),
            artist = trackJson.optString("artist"),
            album = trackJson.optString("album"),
            durationSec = trackJson.optInt("dur", 0),
            imageUrl = trackJson.optString("img"),
            youtubeUrl = normalizedYt,
            streamUrl320 = streamUrl,
            streamUrl160 = streamUrl,
            streamUrl96 = streamUrl,
            sourceTag = trackJson.optString("stag", "Party")
        )
    }

    private fun applyParsedStatePacket(payload: JSONObject) {
        val cur = _roomState.value
        if (!cur.active || cur.isHost) return
        val seq = payload.optLong("seq", payload.optLong("sentAtMs", 0L))
        if (seq > 0L && seq <= lastAppliedSeq) return
        if (seq > 0L) lastAppliedSeq = seq

        val hostName = payload.optString("hostName", "Host").ifBlank { "Host" }
        val djOpen = payload.optBoolean("djOpen", false)
        val voiceEnabled = payload.optBoolean("voiceEnabled", cur.voiceEnabled)
        val isPlaying = payload.optBoolean("isPlaying", false)
        val rawPosMs = payload.optLong("posMs", 0L)
        val sentAt = payload.optLong("sentAtMs", System.currentTimeMillis())
        val latencyShift = if (isPlaying) (System.currentTimeMillis() - sentAt).coerceIn(0L, 120_000L) else 0L
        val targetPosMs = (rawPosMs + latencyShift).coerceAtLeast(0L)

        val trackJson = payload.optJSONObject("track")
        if (trackJson == null || trackJson.optString("title").isBlank()) {
            _roomState.value = cur.copy(
                hostName = hostName,
                djOpen = djOpen,
                voiceEnabled = voiceEnabled,
                connected = true,
                membersSeen = cur.membersSeen + hostName,
                statusText = "Joined #${cur.roomCode} • Host idle"
            )
            return
        }
        val remoteTrack = decodeTrackJson(trackJson)
        _roomState.value = cur.copy(
            hostName = hostName,
            djOpen = djOpen,
            voiceEnabled = voiceEnabled,
            connected = true,
            syncedTrackTitle = remoteTrack.title,
            syncedArtist = remoteTrack.artist,
            syncedTrackImg = remoteTrack.imageUrl,
            syncedIsPlaying = isPlaying,
            membersSeen = cur.membersSeen + hostName,
            statusText = "Listening with $hostName • ${remoteTrack.title}"
        )
        applyRemotePlaybackState(remoteTrack, targetPosMs, isPlaying)
    }

    private suspend fun resolveTrackGuaranteed(track: MusicTrack): MusicTrack {
        val candidate = if (track.youtubeUrl.isBlank() && track.id.startsWith("yt_") && track.id.length > 3) {
            track.copy(youtubeUrl = "https://www.youtube.com/watch?v=${track.id.removePrefix("yt_")}")
        } else {
            track
        }
        if (candidate.bestPlayableUrl().isNotBlank() && !candidate.id.startsWith("yt_")) {
            return candidate
        }
        val direct = runCatching { MusicRepository.resolveStreamUrlsIfNeeded(candidate) }.getOrNull()
        if (direct != null && direct.bestPlayableUrl().isNotBlank()) return direct

        val saavnMatch = runCatching {
            MusicRepository.searchJioSaavnMatch(candidate.title, candidate.artist)
        }.getOrNull()
        if (saavnMatch != null && saavnMatch.bestPlayableUrl().isNotBlank()) {
            return saavnMatch.copy(
                imageUrl = saavnMatch.imageUrl.ifBlank { candidate.imageUrl },
                youtubeUrl = candidate.youtubeUrl.ifBlank { saavnMatch.youtubeUrl }
            )
        }

        val ytCand = runCatching {
            YouTubeNewPipeSource.searchSongs("${candidate.title} ${candidate.artist.substringBefore(",")}".trim(), 3)
                .firstOrNull()
        }.getOrNull()
        if (ytCand != null) {
            val ytResolved = runCatching { MusicRepository.resolveStreamUrlsIfNeeded(ytCand) }.getOrNull()
            if (ytResolved != null && ytResolved.bestPlayableUrl().isNotBlank()) return ytResolved
        }
        return direct ?: candidate
    }

    private fun applyRemotePlaybackState(track: MusicTrack, targetPosMs: Long, isPlaying: Boolean) {
        val ctx = appContext ?: return
        val localSt = MusicPlayerController.state.value
        val curLocal = localSt.currentTrack
        val sameTrack = curLocal != null && (
            curLocal.id == track.id ||
                (curLocal.title.equals(track.title, true) &&
                    curLocal.artist.substringBefore(",").trim().equals(track.artist.substringBefore(",").trim(), true))
            )

        val sig = "${track.id}|${track.title.lowercase()}"
        if (!sameTrack) {
            // Update desired position/play-flag without cancelling an identical in-flight resolution!
            pendingSyncTargetPosMs = targetPosMs
            pendingSyncShouldPlay = isPlaying
            if (resolvingTrackSignature == sig) {
                return
            }
            resolvingTrackSignature = sig
            val token = remoteSyncToken.incrementAndGet()
            val resolveStartedMs = System.currentTimeMillis()
            scope.launch {
                try {
                    val resolved = resolveTrackGuaranteed(track)
                    if (remoteSyncToken.get() != token) return@launch
                    val latestPos = pendingSyncTargetPosMs
                    val latestPlay = pendingSyncShouldPlay
                    val resolveDelayMs = if (latestPlay) {
                        (System.currentTimeMillis() - resolveStartedMs).coerceIn(0L, 15_000L)
                    } else {
                        0L
                    }
                    val finalPosMs = (latestPos + resolveDelayMs).coerceAtLeast(0L)
                    mainHandler.post {
                        if (remoteSyncToken.get() == token && _roomState.value.active) {
                            MusicPlayerController.applyPartySyncState(ctx, resolved, finalPosMs, latestPlay)
                        }
                    }
                } finally {
                    if (resolvingTrackSignature == sig) {
                        resolvingTrackSignature = ""
                    }
                }
            }
        } else {
            resolvingTrackSignature = ""
            mainHandler.post {
                val curPlayback = MusicPlayerController.state.value
                val hasActiveItem = curPlayback.currentTrack != null
                if (curPlayback.isPlaying != isPlaying || !hasActiveItem) {
                    MusicPlayerController.applyPartySyncPlayPause(ctx, isPlaying, targetPosMs)
                } else if (abs(curPlayback.positionMs - targetPosMs) > 2500L) {
                    MusicPlayerController.seekTo(targetPosMs)
                }
            }
        }
    }

    private fun publishReactionPayload(code: String, sender: String, text: String, kind: String = "chat") {
        val obj = JSONObject().apply {
            put("type", "reaction")
            put("room", code)
            put("senderId", devicePeerId)
            put("sender", sender)
            put("text", text)
            put("kind", kind)
            put("sentAtMs", System.currentTimeMillis())
        }
        postTopicMessage(code, obj.toString())
    }

    private fun uploadAttachment(code: String, bytes: ByteArray, fileName: String): String? {
        return runCatching {
            val url = "https://ntfy.sh/${topicForCode(code)}"
            val req = Request.Builder()
                .url(url)
                .header("Filename", fileName)
                .put(bytes.toRequestBody("application/octet-stream".toMediaTypeOrNull()))
                .build()
            NetClient.httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching null
                val json = JSONObject(resp.body?.string().orEmpty())
                json.optJSONObject("attachment")?.optString("url")
            }
        }.getOrNull()
    }

    private fun postTopicMessage(code: String, bodyJson: String): Boolean {
        return runCatching {
            val url = "https://ntfy.sh/${topicForCode(code)}"
            val req = Request.Builder()
                .url(url)
                .post(bodyJson.toRequestBody("text/plain; charset=utf-8".toMediaTypeOrNull()))
                .build()
            NetClient.httpClient.newCall(req).execute().use { it.isSuccessful }
        }.getOrDefault(false)
    }
}
