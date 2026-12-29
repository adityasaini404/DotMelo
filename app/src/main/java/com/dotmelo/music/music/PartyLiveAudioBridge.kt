package com.dotmelo.music.music

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import org.json.JSONObject

/**
 * Cross-platform Real-Time WebRTC Live Audio Room powered by Chromium WebView + Free Google STUN,
 * sharing exact signaling (`type: "rtc"`) with DotMelo Web Studio (`docs/player.html`).
 * Zero native C++ bloat (+0 MB APK overhead) and leaves ExoPlayer music playing smoothly.
 */
object PartyLiveAudioBridge {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var webView: WebView? = null
    private var appCtx: Context? = null
    private var isPageReady: Boolean = false
    private var signalOutCb: ((JSONObject) -> Unit)? = null
    private var statusCb: ((Int, String) -> Unit)? = null
    private var prevAudioMode: Int = AudioManager.MODE_NORMAL
    private var active: Boolean = false

    private const val HTML_ENGINE = """
<!DOCTYPE html><html><head><meta charset="utf-8"></head><body>
<div id="audios"></div>
<script>
const peers = new Map();
const ICE = { iceServers: [{ urls: "stun:stun.l.google.com:19302" }, { urls: "stun:stun1.l.google.com:19302" }] };
let selfId = "", roomCode = "", localStream = null, isMuted = false;

function reportStatus(msg) {
  try { AndroidBridge.onStatus(peers.size, msg); } catch (_) {}
}
function emitSignal(obj) {
  obj.room = roomCode;
  obj.from = selfId;
  try { AndroidBridge.sendSignal(JSON.stringify(obj)); } catch (_) {}
}

async function initCall(peerId, code) {
  selfId = peerId;
  roomCode = code;
  try {
    localStream = await navigator.mediaDevices.getUserMedia({
      audio: { echoCancellation: true, noiseSuppression: true, autoGainControl: true }
    });
    reportStatus("Live Mic Active");
    emitSignal({ action: "hello" });
  } catch (e) {
    reportStatus("Mic unavailable");
  }
}

function createPeer(remoteId) {
  if (peers.has(remoteId)) return peers.get(remoteId);
  const pc = new RTCPeerConnection(ICE);
  peers.set(remoteId, pc);
  if (localStream) {
    localStream.getTracks().forEach(t => pc.addTrack(t, localStream));
  }
  pc.onicecandidate = (ev) => {
    if (ev.candidate) emitSignal({ action: "ice", to: remoteId, candidate: ev.candidate });
  };
  pc.ontrack = (ev) => {
    let el = document.getElementById("a_" + remoteId);
    if (!el) {
      el = document.createElement("audio");
      el.id = "a_" + remoteId;
      el.autoplay = true;
      el.playsInline = true;
      document.getElementById("audios").appendChild(el);
    }
    el.srcObject = ev.streams[0];
    el.play().catch(() => {});
    reportStatus("Connected (" + peers.size + " live)");
  };
  pc.onconnectionstatechange = () => {
    if (["failed", "closed", "disconnected"].includes(pc.connectionState)) {
      closePeer(remoteId);
    }
  };
  return pc;
}

function closePeer(remoteId) {
  const pc = peers.get(remoteId);
  if (pc) { try { pc.close(); } catch (_) {} peers.delete(remoteId); }
  const el = document.getElementById("a_" + remoteId);
  if (el) el.remove();
  reportStatus(peers.size > 0 ? ("Connected (" + peers.size + " live)") : "Live Mic Active");
}

async function onRemoteSignal(msg) {
  if (!msg || msg.from === selfId) return;
  const from = msg.from;
  if (msg.to && msg.to !== selfId) return;

  if (msg.action === "hello") {
    const pc = createPeer(from);
    if (selfId < from) {
      const offer = await pc.createOffer();
      await pc.setLocalDescription(offer);
      emitSignal({ action: "offer", to: from, sdp: offer });
    } else {
      emitSignal({ action: "hello-ack", to: from });
    }
  } else if (msg.action === "hello-ack") {
    if (selfId < from) {
      const pc = createPeer(from);
      const offer = await pc.createOffer();
      await pc.setLocalDescription(offer);
      emitSignal({ action: "offer", to: from, sdp: offer });
    }
  } else if (msg.action === "offer") {
    const pc = createPeer(from);
    await pc.setRemoteDescription(new RTCSessionDescription(msg.sdp));
    const ans = await pc.createAnswer();
    await pc.setLocalDescription(ans);
    emitSignal({ action: "answer", to: from, sdp: ans });
  } else if (msg.action === "answer") {
    const pc = peers.get(from);
    if (pc) await pc.setRemoteDescription(new RTCSessionDescription(msg.sdp));
  } else if (msg.action === "ice") {
    const pc = createPeer(from);
    if (msg.candidate) await pc.addIceCandidate(new RTCIceCandidate(msg.candidate)).catch(() => {});
  } else if (msg.action === "bye") {
    closePeer(from);
  }
}

function setMuted(m) {
  isMuted = !!m;
  if (localStream) localStream.getAudioTracks().forEach(t => { t.enabled = !isMuted; });
  reportStatus(isMuted ? "Mic Muted (Listening)" : (peers.size > 0 ? "Live Talking (" + peers.size + ")" : "Live Mic Active"));
}

function teardown() {
  try { emitSignal({ action: "bye" }); } catch (_) {}
  peers.forEach((_, k) => closePeer(k));
  if (localStream) { localStream.getTracks().forEach(t => t.stop()); localStream = null; }
}
</script></body></html>
"""

    @SuppressLint("SetJavaScriptEnabled")
    fun start(
        context: Context,
        selfPeerId: String,
        roomCode: String,
        onStatus: (Int, String) -> Unit,
        onSignalOut: (JSONObject) -> Unit
    ) {
        val app = context.applicationContext
        appCtx = app
        stop()
        active = true
        signalOutCb = onSignalOut
        statusCb = onStatus

        mainHandler.post {
            runCatching {
                val am = app.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                if (am != null) {
                    prevAudioMode = am.mode
                }
                val wv = WebView(app).apply {
                    layoutParams = ViewGroup.LayoutParams(1, 1)
                    settings.javaScriptEnabled = true
                    settings.mediaPlaybackRequiresUserGesture = false
                    settings.domStorageEnabled = true
                    webChromeClient = object : WebChromeClient() {
                        override fun onPermissionRequest(request: PermissionRequest) {
                            mainHandler.post { runCatching { request.grant(request.resources) } }
                        }
                    }
                    addJavascriptInterface(object {
                        @JavascriptInterface
                        fun sendSignal(jsonStr: String) {
                            runCatching { JSONObject(jsonStr) }.getOrNull()?.let { obj ->
                                signalOutCb?.invoke(obj)
                            }
                        }

                        @JavascriptInterface
                        fun onStatus(count: Int, label: String) {
                            mainHandler.post { statusCb?.invoke(count, label) }
                        }
                    }, "AndroidBridge")

                    webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView?, url: String?) {
                            if (!active) return
                            isPageReady = true
                            val safePeer = JSONObject.quote(selfPeerId)
                            val safeRoom = JSONObject.quote(roomCode)
                            evaluateJavascript("initCall($safePeer, $safeRoom);", null)
                        }
                    }
                }
                webView = wv
                wv.loadDataWithBaseURL(
                    "https://adityasaini404.github.io/DotMelo/",
                    HTML_ENGINE,
                    "text/html",
                    "UTF-8",
                    null
                )
            }.onFailure {
                onStatus(0, "Live audio unavailable on this device")
            }
        }
    }

    fun onRemoteSignal(signal: JSONObject) {
        if (!active || !isPageReady) return
        mainHandler.post {
            webView?.evaluateJavascript("onRemoteSignal(${signal});", null)
        }
    }

    fun setMuted(muted: Boolean) {
        if (!active || !isPageReady) return
        mainHandler.post {
            webView?.evaluateJavascript("setMuted(${if (muted) "true" else "false"});", null)
        }
    }

    fun stop() {
        active = false
        isPageReady = false
        signalOutCb = null
        statusCb = null
        mainHandler.post {
            runCatching {
                webView?.evaluateJavascript("teardown();", null)
                webView?.stopLoading()
                webView?.destroy()
            }
            webView = null
            runCatching {
                val am = appCtx?.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                if (am != null) am.mode = prevAudioMode
            }
        }
    }
}
