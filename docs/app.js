const REPO_OWNER = "adityasaini404";
const REPO_NAME = "DotMelo";
const audioEl = document.getElementById("audioEl");
const peerId = "spa_" + Math.random().toString(36).slice(2, 10);
const INVIDIOUS_SEEDS = ["https://yt.chocolatemoo53.com", "https://yewtu.be", "https://inv.nadeko.net"];
let liveInvidiousBases = [...INVIDIOUS_SEEDS];
const searchCache = new Map();
const isPhoneUa = /Android|iPhone|iPad|iPod|Mobile/i.test(navigator.userAgent);

const LS_LIKED = "dotmelo_liked_v1";
const LS_RECENT = "dotmelo_recent_v1";
const loadLs = (k) => { try { return JSON.parse(localStorage.getItem(k) || "[]") || []; } catch (_) { return []; } };
const saveLs = (k, v) => { try { localStorage.setItem(k, JSON.stringify(v)); } catch (_) {} };

const VALID_ROUTES = ["home", "player", "party", "lyrics", "library", "showcase", "downloads"];
const state = {
  route: "home",
  libTab: "liked",
  isLocalDesktop: false,
  proxyBase: "",
  activeEngine: "none",
  ytPlayer: null,
  ytReady: false,
  pendingYtLoad: null,
  videoOpen: false,
  discoverList: [],
  liked: loadLs(LS_LIKED),
  recent: loadLs(LS_RECENT),
  queue: [],
  idx: -1,
  shuffle: false,
  repeatMode: "off",
  autoRadio: true,
  autoRadioLoading: false,
  currentMoodQuery: "Trending Hindi Songs",
  vibes: [
    { label: "Studio 1.0x", rate: 1.0 },
    { label: "Slowed 0.85x", rate: 0.85 },
    { label: "Crisp 1.05x", rate: 1.05 },
    { label: "Nightcore 1.15x", rate: 1.15 }
  ],
  vibeIdx: 0,
  syncedLyrics: [],
  seenIds: new Set(),
  voiceDucked: false,
  rtc: { joined: false, muted: false, localStream: null, peers: new Map() },
  party: {
    active: false, code: "", isHost: false, liveAudioAllowed: false,
    nick: isPhoneUa ? "Mobile" : "Laptop", hostName: "", ws: null, wsOpen: false,
    lastAppliedSeq: 0, timer: null, pollTimer: null, activeSubTab: "chat",
    reactions: [], members: new Set(), pendingRequests: [], syncToken: 0,
    lastRemotePacket: null, autoplayBlocked: false
  }
};

document.getElementById("nickInput").value = state.party.nick;

// Visualizer bars
const vizStrip = document.getElementById("vizStrip");
for (let i = 0; i < 28; i++) {
  const b = document.createElement("span");
  b.className = "viz-bar";
  b.style.height = `${6 + (i % 5) * 3}px`;
  b.style.animationDelay = `${(i * 0.06).toFixed(2)}s`;
  vizStrip.appendChild(b);
}

// Theme & Family Preferences
const rootHtml = document.documentElement;
const themeBtn = document.getElementById("themeBtn");
const familySelect = document.getElementById("familySelect");
function applyPrefs() {
  const th = localStorage.getItem("dotmelo_web_theme") || "dark";
  const fm = localStorage.getItem("dotmelo_web_family") || "dotmatrix";
  rootHtml.setAttribute("data-theme", th);
  rootHtml.setAttribute("data-family", fm);
  themeBtn.textContent = th === "light" ? "● DARK" : "○ LIGHT";
  familySelect.value = fm;
}
applyPrefs();
themeBtn.onclick = () => {
  localStorage.setItem("dotmelo_web_theme", rootHtml.getAttribute("data-theme") === "light" ? "dark" : "light");
  applyPrefs();
};
familySelect.onchange = () => { localStorage.setItem("dotmelo_web_family", familySelect.value); applyPrefs(); };

// ==================== SPA ROUTER ====================
function navigateTo(route, pushHist = true) {
  const clean = VALID_ROUTES.includes(route) ? route : "home";
  const prev = state.route;
  state.route = clean;
  rootHtml.setAttribute("data-route", clean);
  document.getElementById("topRoutePill").textContent = clean.toUpperCase();
  document.querySelectorAll("[data-route]").forEach(el => {
    if (el.classList.contains("side-nav-btn") || el.classList.contains("mob-tab")) {
      el.classList.toggle("active", el.dataset.route === clean);
    }
  });
  if (clean === "library") renderLibraryList();
  if (clean === "party") renderPartyPlaylist();
  if (pushHist && prev !== clean) {
    try { history.pushState({ route: clean }, "", `${location.search}#${clean}`); } catch (_) {}
  }
  window.scrollTo({ top: 0, behavior: "smooth" });
}
document.querySelectorAll("[data-route]").forEach(el => {
  el.addEventListener("click", (e) => {
    e.preventDefault();
    navigateTo(el.dataset.route, true);
  });
});
window.addEventListener("popstate", (ev) => {
  const hashRoute = location.hash.replace("#", "");
  navigateTo(ev.state?.route || (VALID_ROUTES.includes(hashRoute) ? hashRoute : "home"), false);
});
document.getElementById("dockTrackTrigger").onclick = () => navigateTo("player", true);
document.getElementById("smartBackBtn").onclick = () => {
  if (document.getElementById("shareModal").classList.contains("open")) { document.getElementById("shareModal").classList.remove("open"); return; }
  if (document.getElementById("shotLightbox").classList.contains("open")) { closeLightbox(); return; }
  if (state.videoOpen) { placeYtHost(false); return; }
  if (state.route !== "home") { navigateTo("home", true); return; }
  const inp = document.getElementById("searchInput");
  if (inp.value.trim()) { inp.value = ""; fetchCatalog(state.currentMoodQuery); return; }
  if (history.length > 1) history.back();
};

function fmtSec(s) { s = Math.max(0, Math.floor(s || 0)); return `${Math.floor(s / 60)}:${String(s % 60).padStart(2, "0")}`; }
function escapeHtml(s) { return String(s || "").replace(/[&<>"']/g, m => ({ "&":"&amp;","<":"&lt;",">":"&gt;",'"':"&quot;","'":"&#39;" }[m])); }
function baseVol() { return Math.max(0.05, parseFloat(document.getElementById("volRange").value || "0.95")); }
function applyEffectiveMusicVolume() {
  const target = state.voiceDucked ? Math.min(0.34, baseVol() * 0.36) : baseVol();
  audioEl.volume = target;
  if (state.ytPlayer?.setVolume) try { state.ytPlayer.setVolume(Math.round(target * 100)); } catch (_) {}
}
function setVoiceDucking(duck) { state.voiceDucked = !!duck; applyEffectiveMusicVolume(); }

function unlockBrowserMedia() {
  try {
    const AudioCtx = window.AudioContext || window.webkitAudioContext;
    if (AudioCtx) { const ctx = new AudioCtx(); if (ctx.state === "suspended") ctx.resume().catch(() => {}); }
  } catch (_) {}
  try {
    if (!audioEl.src) { audioEl.muted = true; audioEl.play().then(() => { audioEl.pause(); audioEl.muted = false; }).catch(() => { audioEl.muted = false; }); }
  } catch (_) {}
}

window.onYouTubeIframeAPIReady = () => {
  state.ytPlayer = new YT.Player("ytPlayerMount", {
    height: "100%", width: "100%",
    playerVars: { autoplay: 1, controls: 1, rel: 0, playsinline: 1, modestbranding: 1 },
    events: {
      onReady: () => {
        state.ytReady = true;
        if (state.pendingYtLoad) { const p = state.pendingYtLoad; state.pendingYtLoad = null; loadYtPlayback(p.vid, p.seekSec, p.autoPlay); }
      },
      onStateChange: (ev) => {
        if (state.activeEngine !== "yt") return;
        if (ev.data === YT.PlayerState.PLAYING) { state.party.autoplayBlocked = false; updateSyncUnlockBanner(); syncPlayButtonsUi(true); broadcastPartyState(); }
        else if (ev.data === YT.PlayerState.PAUSED) { syncPlayButtonsUi(false); broadcastPartyState(); }
        else if (ev.data === YT.PlayerState.ENDED) { onTrackEndedUnified(); }
      }
    }
  });
};

function syncPlayButtonsUi(playing) {
  const lbl = playing ? "❚❚ Pause" : "▶ Play";
  ["playBtn", "mPlayBtn", "pPlayBtn"].forEach(id => { document.getElementById(id).textContent = lbl; });
  vizStrip.classList.toggle("playing", !!playing);
  if (state.party.active) document.getElementById("pPlayerStatus").textContent = playing ? "● PLAYING IN PARTY SYNC" : "❚❚ PAUSED IN PARTY";
}

function updateSyncUnlockBanner() {
  const bar = document.getElementById("syncUnlockBar");
  const show = state.party.active && !state.party.isHost && state.party.autoplayBlocked;
  bar.classList.toggle("hidden", !show);
  if (show && state.party.lastRemotePacket?.track) {
    document.getElementById("syncUnlockTitle").textContent = `▶ Tap to Play '${state.party.lastRemotePacket.track.title}' Live with #${state.party.code}`;
  }
}
document.getElementById("syncUnlockBar").onclick = async () => {
  unlockBrowserMedia(); state.party.autoplayBlocked = false; updateSyncUnlockBanner();
  if (state.party.lastRemotePacket) await handleRemotePartyState(state.party.lastRemotePacket, true);
  else togglePlayPauseUnified();
};

function placeYtHost(showVideo) {
  state.videoOpen = !!showVideo;
  const stage = document.getElementById("videoStage");
  const hidden = document.getElementById("ytHiddenHost");
  const artBox = document.getElementById("stageArtBox");
  const el = state.ytPlayer?.getIframe?.() || document.getElementById("ytPlayerMount");
  if (showVideo) {
    stage.classList.add("open"); artBox.classList.add("hidden");
    if (el && el.parentNode !== stage) { stage.innerHTML = ""; stage.appendChild(el); }
    document.getElementById("toggleVideoBtn").textContent = "♫ Audio Art";
  } else {
    stage.classList.remove("open"); artBox.classList.remove("hidden");
    if (el && el.parentNode !== hidden) { hidden.innerHTML = ""; hidden.appendChild(el); }
    document.getElementById("toggleVideoBtn").textContent = "▶ Video Mode";
  }
}

function loadYtPlayback(vid, seekSec = 0, autoPlay = true) {
  audioEl.pause();
  state.activeEngine = "yt";
  if (!state.ytReady || !state.ytPlayer) { state.pendingYtLoad = { vid, seekSec, autoPlay }; return; }
  state.ytPlayer.setPlaybackRate?.(state.vibes[state.vibeIdx].rate);
  applyEffectiveMusicVolume();
  if (autoPlay) {
    state.ytPlayer.loadVideoById({ videoId: vid, startSeconds: Math.floor(seekSec || 0) });
    if (state.party.active && !state.party.isHost) {
      setTimeout(() => {
        const ys = state.ytPlayer?.getPlayerState?.();
        if (state.activeEngine === "yt" && ys !== YT.PlayerState.PLAYING && ys !== YT.PlayerState.BUFFERING) {
          state.party.autoplayBlocked = true; updateSyncUnlockBanner();
        }
      }, 1150);
    }
  } else { state.ytPlayer.cueVideoById({ videoId: vid, startSeconds: Math.floor(seekSec || 0) }); }
  placeYtHost(state.videoOpen);
}

// ==================== MUSIC ENGINE ====================
async function hydrateCorsInvidiousInstances() {
  try {
    const resp = await fetch("https://api.invidious.io/instances.json", { signal: AbortSignal.timeout(3800) });
    if (!resp.ok) return;
    const arr = await resp.json();
    const corsNodes = arr.filter(x => x[1] && x[1].cors === true && x[1].api === true && x[1].uri).map(x => x[1].uri.replace(/\/$/, ""));
    if (corsNodes.length) liveInvidiousBases = Array.from(new Set([...INVIDIOUS_SEEDS, ...corsNodes])).slice(0, 6);
  } catch (_) {}
}

async function searchInvidiousFullTracks(query, limit = 16) {
  const cacheKey = `${query.toLowerCase().trim()}_${limit}`;
  if (searchCache.has(cacheKey)) return searchCache.get(cacheKey);
  const racers = liveInvidiousBases.slice(0, 5).map(async (base) => {
    const ctrl = new AbortController();
    const to = setTimeout(() => ctrl.abort(), 4500);
    try {
      const r = await fetch(`${base}/api/v1/search?q=${encodeURIComponent(query)}&type=video`, { signal: ctrl.signal });
      clearTimeout(to);
      if (!r.ok) throw new Error("bad_status");
      const items = await r.json();
      if (!Array.isArray(items) || !items.length) throw new Error("empty");
      const mapped = [];
      for (const it of items) {
        if (it.type !== "video" || !it.videoId || (it.lengthSeconds || 0) < 45 || (it.lengthSeconds || 0) > 2400) continue;
        mapped.push({
          id: "yt_" + it.videoId, youtubeId: it.videoId, title: it.title || query,
          artist: (it.author || "YouTube Music").replace(/\s*-\s*Topic$/i, ""),
          album: "Full Track", dur: it.lengthSeconds || 0,
          img: `https://i.ytimg.com/vi/${it.videoId}/hqdefault.jpg`, stag: "FULL HD"
        });
        if (mapped.length >= limit) break;
      }
      if (!mapped.length) throw new Error("no_tracks");
      return mapped;
    } catch (err) { clearTimeout(to); throw err; }
  });
  try { const best = await Promise.any(racers); searchCache.set(cacheKey, best); return best; } catch (_) { return []; }
}

async function detectDesktopProxy() {
  if (isPhoneUa) return false;
  const cands = (location.hostname === "127.0.0.1" || location.hostname === "localhost") ? ["", "http://127.0.0.1:48480"] : ["http://127.0.0.1:48480"];
  for (const base of cands) {
    try {
      const r = await fetch(`${base}/api/ping`, { signal: AbortSignal.timeout(1200) });
      if (r.ok) { state.isLocalDesktop = true; state.proxyBase = base; return true; }
    } catch (_) {}
  }
  return false;
}

async function searchUnifiedTracks(query, limit = 16) {
  if (state.isLocalDesktop) {
    try { const r = await fetch(`${state.proxyBase}/api/search?q=${encodeURIComponent(query)}`); const d = await r.json(); if (Array.isArray(d) && d.length) return d.slice(0, limit); } catch (_) {}
  }
  const [yt, aud] = await Promise.all([
    searchInvidiousFullTracks(`${query} song`, limit),
    (async () => {
      try {
        const ar = await fetch(`https://api.audius.co/v1/tracks/search?query=${encodeURIComponent(query)}&app_name=DotMelo&limit=6`, { signal: AbortSignal.timeout(3800) });
        if (!ar.ok) return [];
        const aj = await ar.json();
        return (aj.data || []).filter(t => t.id && t.title).map(t => ({
          id: "au_" + t.id, title: t.title, artist: (t.user && t.user.name) || "Audius Artist",
          album: "Audius MP3", dur: t.duration || 0, img: (t.artwork && (t.artwork["480x480"] || t.artwork["150x150"])) || "icon.png",
          streamUrl: `https://api.audius.co/v1/tracks/${t.id}/stream?app_name=DotMelo`, stag: "FULL MP3"
        }));
      } catch (_) { return []; }
    })()
  ]);
  return yt.length ? yt : aud;
}

async function fetchCatalog(query) {
  state.currentMoodQuery = query || "Trending Hindi Songs";
  document.getElementById("listHeading").textContent = query ? `Catalog • ${query}` : "Trending Full Catalog";
  document.getElementById("trackList").innerHTML = `<div class="skeleton-row"></div><div class="skeleton-row"></div><div class="skeleton-row"></div><div class="skeleton-row"></div>`;
  const tracks = await searchUnifiedTracks(state.currentMoodQuery, 16);
  if (tracks.length) {
    state.discoverList = tracks;
    if (!state.queue.length) { state.queue = [...tracks]; updateLibraryCounts(); renderPartyPlaylist(); }
    document.getElementById("catalogMeta").textContent = `${tracks.length} Full Tracks Ready`;
    renderTrackRows("trackList", state.discoverList);
    return;
  }
  document.getElementById("trackList").innerHTML = `<p style="color:var(--muted);padding:18px;">Unable to load tracks right now. Try searching again.</p>`;
}

function isLiked(id) { return state.liked.some(x => x.id === id); }
function toggleLikeTrack(tr) {
  if (!tr) return;
  if (isLiked(tr.id)) state.liked = state.liked.filter(x => x.id !== tr.id);
  else state.liked = [tr, ...state.liked].slice(0, 120);
  saveLs(LS_LIKED, state.liked); updateLibraryCounts(); syncStageLikeButton();
  renderTrackRows("trackList", state.discoverList);
  if (state.route === "library") renderLibraryList();
}
function recordHistory(tr) {
  if (!tr) return;
  state.recent = [tr, ...state.recent.filter(x => x.id !== tr.id)].slice(0, 60);
  saveLs(LS_RECENT, state.recent);
}
function updateLibraryCounts() {
  document.getElementById("likedCount").textContent = String(state.liked.length);
  document.getElementById("queueCount").textContent = String(state.queue.length);
  document.getElementById("pQueueCount").textContent = String(state.queue.length);
}
function syncStageLikeButton() {
  const tr = state.queue[state.idx]; const on = tr && isLiked(tr.id);
  const btn = document.getElementById("stageLikeBtn");
  btn.textContent = on ? "♥ Liked" : "♡ Like"; btn.classList.toggle("active-toggle", !!on);
}

function renderTrackRows(containerId, list, isQueueSource = false) {
  updateLibraryCounts();
  const listEl = document.getElementById(containerId);
  if (!listEl) return;
  if (!list.length) { listEl.innerHTML = `<p style="color:var(--muted);padding:18px;">No songs here yet.</p>`; return; }
  const curId = state.queue[state.idx]?.id;
  listEl.innerHTML = "";
  list.forEach((tr, i) => {
    const row = document.createElement("div");
    row.className = "track-item" + (tr.id && tr.id === curId ? " active" : "");
    const durTxt = tr.dur > 0 ? ` • ${fmtSec(tr.dur)}` : "";
    const likedOn = isLiked(tr.id);
    const partyBtn = (state.party.active && !state.party.isHost) ? `<button class="suggest-chip-btn" data-sug="${i}" type="button">♪ Suggest</button>` : "";
    row.innerHTML = `
      <img src="${tr.img || 'icon.png'}" loading="lazy" onerror="this.src='icon.png'" alt="" />
      <div class="track-meta"><strong>${escapeHtml(tr.title)}</strong><span>${escapeHtml(tr.artist)}${durTxt}</span></div>
      <div class="track-actions">
        ${partyBtn}
        <button class="mini-icon-btn ${likedOn ? 'liked' : ''}" data-like="${i}" type="button">${likedOn ? '♥' : '♡'}</button>
        <span class="badge">${escapeHtml(tr.stag || "FULL")}</span>
      </div>
    `;
    row.querySelector(`[data-like="${i}"]`).onclick = (e) => { e.stopPropagation(); toggleLikeTrack(tr); };
    const sb = row.querySelector(`[data-sug="${i}"]`);
    if (sb) { sb.onclick = (e) => { e.stopPropagation(); sendTrackSuggestion(tr); sb.textContent = "Sent ✓"; setTimeout(() => { sb.textContent = "♪ Suggest"; }, 1800); }; }
    row.onclick = () => {
      unlockBrowserMedia();
      if (isQueueSource) playTrackAt(i);
      else { state.queue = [...list]; playTrackAt(i); }
      if (window.innerWidth <= 880) navigateTo("player", true);
    };
    listEl.appendChild(row);
  });
}

function renderLibraryList() {
  const map = { liked: state.liked, recent: state.recent, queue: state.queue };
  renderTrackRows("libraryList", map[state.libTab] || state.liked, state.libTab === "queue");
}
document.querySelectorAll("[data-libtab]").forEach(b => {
  b.onclick = () => {
    state.libTab = b.dataset.libtab;
    document.querySelectorAll("[data-libtab]").forEach(x => x.classList.toggle("active", x === b));
    renderLibraryList();
  };
});

async function replenishAutoRadio(seedTrack) {
  if (!state.autoRadio || state.autoRadioLoading || !seedTrack) return;
  if (state.party.active && !state.party.isHost) return;
  state.autoRadioLoading = true;
  try {
    const artistClean = (seedTrack.artist || "").split(",")[0].trim();
    const hits = await searchUnifiedTracks(`${artistClean || seedTrack.title} similar hits`, 10);
    const fresh = hits.filter(h => !state.queue.some(q => q.id === h.id));
    if (fresh.length) {
      state.queue = [...state.queue, ...fresh];
      updateLibraryCounts(); renderPartyPlaylist(); if (state.route === "library" && state.libTab === "queue") renderLibraryList();
      if (state.party.active && state.party.isHost) broadcastPartyState();
    }
  } finally { state.autoRadioLoading = false; }
}

async function playTrackAt(index, seekSec = 0, autoPlay = true, skipBroadcast = false) {
  if (index < 0 || index >= state.queue.length) return;
  state.idx = index;
  const tr = state.queue[index];
  const art = tr.img || "icon.png";
  recordHistory(tr);
  document.getElementById("dockTitle").textContent = tr.title;
  document.getElementById("dockArtist").textContent = tr.artist;
  document.getElementById("dockArt").src = art;
  document.getElementById("heroTitle").textContent = tr.title;
  document.getElementById("heroArtist").textContent = `${tr.artist}${tr.dur > 0 ? " • " + fmtSec(tr.dur) : ""}`;
  document.getElementById("heroArt").src = art;
  document.getElementById("pPlayerTitle").textContent = tr.title;
  document.getElementById("pPlayerArtist").textContent = tr.artist;
  document.getElementById("pPlayerArt").src = art;
  document.getElementById("lyricsTrackMeta").textContent = `${tr.title} — ${tr.artist}`;
  document.getElementById("stageSourceBadge").textContent = tr.stag || "FULL TRACK";
  document.getElementById("suggestHeroBtn").classList.toggle("hidden", !state.party.active || state.party.isHost);
  syncStageLikeButton(); renderTrackRows("trackList", state.discoverList); renderPartyPlaylist(); loadLyricsForTrack(tr);
  if (state.route === "library") renderLibraryList();

  if (tr.streamUrl) {
    if (state.ytPlayer?.pauseVideo) try { state.ytPlayer.pauseVideo(); } catch (_) {}
    placeYtHost(false); state.activeEngine = "audio";
    let playableUrl = tr.streamUrl;
    if (state.isLocalDesktop && playableUrl.startsWith("https://")) playableUrl = `${state.proxyBase}/api/stream?url=${encodeURIComponent(playableUrl)}`;
    audioEl.src = playableUrl; audioEl.playbackRate = state.vibes[state.vibeIdx].rate; applyEffectiveMusicVolume();
    audioEl.onloadedmetadata = () => { if (seekSec > 1 && audioEl.duration > seekSec) audioEl.currentTime = seekSec; };
    if (autoPlay) {
      audioEl.play().then(() => { state.party.autoplayBlocked = false; updateSyncUnlockBanner(); }).catch(() => {
        if (state.party.active && !state.party.isHost) { state.party.autoplayBlocked = true; updateSyncUnlockBanner(); }
      });
    } else audioEl.pause();
  } else {
    let vid = tr.youtubeId;
    if (!vid) { const found = await searchInvidiousFullTracks(`${tr.title} ${(tr.artist || "").split(",")[0]}`, 2); if (found.length) vid = found[0].youtubeId; }
    if (vid) { tr.youtubeId = vid; loadYtPlayback(vid, seekSec, autoPlay); }
  }
  if (!skipBroadcast) broadcastPartyState();
  if (state.queue.length - state.idx <= 2) replenishAutoRadio(tr);
}

function onTrackEndedUnified() {
  if (state.party.active && !state.party.isHost) return;
  if (state.repeatMode === "one") { seekUnified(0); togglePlayPauseUnified(true); return; }
  if (state.shuffle && state.queue.length > 1) {
    let r = Math.floor(Math.random() * state.queue.length); if (r === state.idx) r = (state.idx + 1) % state.queue.length;
    playTrackAt(r); return;
  }
  if (state.idx + 1 < state.queue.length) playTrackAt(state.idx + 1);
  else if (state.repeatMode === "all" && state.queue.length) playTrackAt(0);
}

function getCurrentPlaybackSnapshot() {
  if (state.activeEngine === "yt" && state.ytPlayer?.getCurrentTime) {
    const dur = state.ytPlayer.getDuration?.() || 0, cur = state.ytPlayer.getCurrentTime?.() || 0, ys = state.ytPlayer.getPlayerState?.();
    return { cur, dur, isPlaying: ys === YT.PlayerState.PLAYING || ys === YT.PlayerState.BUFFERING };
  }
  return { cur: audioEl.currentTime || 0, dur: audioEl.duration || 0, isPlaying: !audioEl.paused };
}
function seekUnified(sec) { if (state.activeEngine === "yt" && state.ytPlayer?.seekTo) state.ytPlayer.seekTo(sec, true); else if (audioEl.duration > 0) audioEl.currentTime = sec; }
function togglePlayPauseUnified(forcePlay = null) {
  unlockBrowserMedia();
  if (state.idx < 0 && state.queue.length) return playTrackAt(0);
  if (state.activeEngine === "yt" && state.ytPlayer) {
    const ys = state.ytPlayer.getPlayerState?.();
    const shouldPlay = forcePlay !== null ? forcePlay : ys !== YT.PlayerState.PLAYING;
    shouldPlay ? state.ytPlayer.playVideo() : state.ytPlayer.pauseVideo();
  } else {
    const shouldPlay = forcePlay !== null ? forcePlay : audioEl.paused;
    shouldPlay ? audioEl.play().catch(() => {}) : audioEl.pause();
  }
}

setInterval(() => {
  if (state.idx < 0) return;
  const { cur, dur, isPlaying } = getCurrentPlaybackSnapshot();
  const cStr = fmtSec(cur), dStr = fmtSec(dur), sVal = dur > 0 ? Math.round((cur / dur) * 1000) : 0;
  ["curTime", "mCurTime", "pCurTime"].forEach(id => { document.getElementById(id).textContent = cStr; });
  ["totTime", "mTotTime", "pTotTime"].forEach(id => { document.getElementById(id).textContent = dStr; });
  ["seekRange", "mSeekRange", "pSeekRange"].forEach(id => { document.getElementById(id).value = sVal; });
  syncPlayButtonsUi(isPlaying);

  if (state.syncedLyrics.length) {
    const ms = cur * 1000; let ai = 0;
    for (let i = 0; i < state.syncedLyrics.length; i++) { if (state.syncedLyrics[i].ms <= ms + 220) ai = i; else break; }
    document.querySelectorAll("#lyricsBox .lyric-line").forEach((el, i) => {
      const on = i === ai; el.classList.toggle("active", on);
      if (on) el.scrollIntoView({ block: "nearest", behavior: "smooth" });
    });
  }
}, 350);

audioEl.onplay = () => { if (state.activeEngine === "audio") { state.party.autoplayBlocked = false; updateSyncUnlockBanner(); broadcastPartyState(); } };
audioEl.onpause = () => { if (state.activeEngine === "audio") broadcastPartyState(); };
audioEl.onended = () => { if (state.activeEngine === "audio") onTrackEndedUnified(); };

["playBtn", "mPlayBtn", "pPlayBtn"].forEach(id => { document.getElementById(id).onclick = () => togglePlayPauseUnified(); });
["prevBtn", "mPrevBtn", "pPrevBtn"].forEach(id => { document.getElementById(id).onclick = () => playTrackAt(state.idx > 0 ? state.idx - 1 : state.queue.length - 1); });
["nextBtn", "mNextBtn", "pNextBtn"].forEach(id => { document.getElementById(id).onclick = () => onTrackEndedUnified(); });
document.getElementById("stageLikeBtn").onclick = () => toggleLikeTrack(state.queue[state.idx]);

function updateShuffleRepeatUi() {
  ["shuffleBtn", "mShuffleBtn", "pShuffleBtn"].forEach(id => document.getElementById(id).classList.toggle("active-toggle", state.shuffle));
  const rTxt = state.repeatMode === "one" ? "🔂 1" : state.repeatMode === "all" ? "🔁 All" : "🔁 Off";
  ["repeatBtn", "mRepeatBtn"].forEach(id => { const el = document.getElementById(id); el.textContent = rTxt; el.classList.toggle("active-toggle", state.repeatMode !== "off"); });
}
function toggleShuffleMode() { state.shuffle = !state.shuffle; updateShuffleRepeatUi(); }
["shuffleBtn", "mShuffleBtn", "pShuffleBtn"].forEach(id => { document.getElementById(id).onclick = toggleShuffleMode; });
document.getElementById("shuffleAllBtn").onclick = () => {
  unlockBrowserMedia();
  const pool = [...state.discoverList]; if (!pool.length) return;
  for (let i = pool.length - 1; i > 0; i--) { const j = Math.floor(Math.random() * (i + 1)); [pool[i], pool[j]] = [pool[j], pool[i]]; }
  state.shuffle = true; state.queue = pool; updateShuffleRepeatUi(); playTrackAt(0);
};
function cycleRepeatMode() { const m = ["off", "all", "one"]; state.repeatMode = m[(m.indexOf(state.repeatMode) + 1) % m.length]; updateShuffleRepeatUi(); }
document.getElementById("repeatBtn").onclick = cycleRepeatMode;
document.getElementById("mRepeatBtn").onclick = cycleRepeatMode;

document.getElementById("autoRadioBtn").onclick = () => {
  state.autoRadio = !state.autoRadio;
  const el = document.getElementById("autoRadioBtn"); el.textContent = `∞ Auto-Radio: ${state.autoRadio ? "ON" : "OFF"}`; el.classList.toggle("active-toggle", state.autoRadio);
};
function cycleVibe() {
  state.vibeIdx = (state.vibeIdx + 1) % state.vibes.length;
  const v = state.vibes[state.vibeIdx]; audioEl.playbackRate = v.rate;
  if (state.ytPlayer?.setPlaybackRate) try { state.ytPlayer.setPlaybackRate(v.rate); } catch (_) {}
  document.getElementById("speedBtn").textContent = `${v.rate}x`; document.getElementById("mVibeBtn").textContent = `Vibe: ${v.label}`;
}
document.getElementById("speedBtn").onclick = cycleVibe;
document.getElementById("mVibeBtn").onclick = cycleVibe;

function handleSeekInput(e) { const { dur } = getCurrentPlaybackSnapshot(); if (dur > 0) seekUnified((e.target.value / 1000) * dur); }
["seekRange", "mSeekRange", "pSeekRange"].forEach(id => { const el = document.getElementById(id); el.oninput = handleSeekInput; el.onchange = () => broadcastPartyState(); });
document.getElementById("volRange").oninput = () => applyEffectiveMusicVolume();
document.getElementById("toggleVideoBtn").onclick = () => placeYtHost(!state.videoOpen);
document.getElementById("suggestHeroBtn").onclick = () => sendTrackSuggestion(state.queue[state.idx]);

async function loadLyricsForTrack(tr) {
  const box = document.getElementById("lyricsBox");
  state.syncedLyrics = []; box.innerHTML = `<p class="lyric-line">Fetching lyrics...</p>`;
  try {
    const clean = tr.title.replace(/\([^)]*\)|\[[^\]]*\]|Lyrical:|Official\s*Video|Full\s*Song/gi, "").trim();
    const artist = (tr.artist || "").split(",")[0].trim();
    const resp = await fetch(`https://lrclib.net/api/search?q=${encodeURIComponent(clean + " " + artist)}`, { signal: AbortSignal.timeout(4500) });
    const arr = await resp.json();
    const hit = Array.isArray(arr) && (arr.find(x => x.syncedLyrics) || arr[0]);
    if (hit?.syncedLyrics) {
      const parsed = [];
      for (const ln of hit.syncedLyrics.split(/\r?\n/)) {
        const m = ln.match(/^\[(\d+):(\d+(?:\.\d+)?)\](.*)$/);
        if (m && m[3].trim()) parsed.push({ ms: parseInt(m[1], 10) * 60000 + Math.round(parseFloat(m[2]) * 1000), text: m[3].trim() });
      }
      state.syncedLyrics = parsed;
      box.innerHTML = parsed.map(l => `<p class="lyric-line" data-ms="${l.ms}">${escapeHtml(l.text)}</p>`).join("");
      box.querySelectorAll("[data-ms]").forEach(el => { el.onclick = () => seekUnified(parseInt(el.dataset.ms, 10) / 1000); });
      return;
    }
    if (hit?.plainLyrics) { box.innerHTML = hit.plainLyrics.split(/\r?\n/).filter(Boolean).map(l => `<p class="lyric-line active" style="opacity:0.88;font-size:0.95rem;">${escapeHtml(l)}</p>`).join(""); return; }
  } catch (_) {}
  box.innerHTML = `<p class="lyric-line">Lyrics unavailable for this track.</p>`;
}

// ==================== PARTY STUDIO ENGINE ====================
function sendTrackSuggestion(tr, addToQueueOnly = false) {
  if (!state.party.active || !tr) return;
  if (state.party.isHost) {
    if (addToQueueOnly) { if (!state.queue.some(x => x.id === tr.id)) state.queue.push(tr); updateLibraryCounts(); renderPartyPlaylist(); broadcastPartyState(); }
    else { state.queue = [tr, ...state.queue.filter(x => x.id !== tr.id)]; playTrackAt(0); }
    return;
  }
  const ytUrl = tr.youtubeId ? `https://www.youtube.com/watch?v=${tr.youtubeId}` : "";
  postToParty({ type: "request", room: state.party.code, senderId: peerId, sender: state.party.nick, sentAtMs: Date.now(), track: { id: tr.id, title: tr.title, artist: tr.artist, album: tr.album || "", dur: tr.dur || 0, img: tr.img || "", yt: ytUrl, url: tr.streamUrl || "" } });
  pushChatFeed({ id: "req_loc_" + Date.now(), sender: state.party.nick, text: `suggested '${tr.title}' — waiting approval`, kind: "system", ts: Date.now() });
}

function switchPartySubTab(tab) {
  state.party.activeSubTab = tab;
  document.querySelectorAll(".party-subtabs .ptab").forEach(b => b.classList.toggle("active", b.dataset.ptab === tab));
  document.getElementById("pPanelChat").classList.toggle("hidden", tab !== "chat");
  document.getElementById("pPanelPlaylist").classList.toggle("hidden", tab !== "playlist");
  document.getElementById("pPanelSuggest").classList.toggle("hidden", tab !== "suggest");
  document.getElementById("pPanelRequests").classList.toggle("hidden", tab !== "requests");
  if (tab === "suggest" && !document.getElementById("partySearchResults").children.length) runPartySongSearch("Trending Hindi Songs");
}
document.querySelectorAll(".party-subtabs .ptab").forEach(b => { b.onclick = () => switchPartySubTab(b.dataset.ptab); });

function fmtClock(ms) { const d = new Date(ms || Date.now()); return `${String(d.getHours()).padStart(2,"0")}:${String(d.getMinutes()).padStart(2,"0")}`; }
function pushChatFeed(ev) {
  if (ev.id && state.party.reactions.some(x => x.id === ev.id)) return;
  state.party.reactions.unshift(ev);
  if (state.party.reactions.length > 60) state.party.reactions = state.party.reactions.slice(0, 60);
  renderChatFeed();
}
function renderChatFeed() {
  const feed = document.getElementById("partyFeed");
  if (!state.party.reactions.length) { feed.innerHTML = `<div class="chat-system">No messages yet — say hi!</div>`; return; }
  feed.innerHTML = "";
  state.party.reactions.slice(0, 40).slice().reverse().forEach(r => {
    if (r.kind === "system") { const div = document.createElement("div"); div.className = "chat-system"; div.textContent = `${r.sender} ${r.text} • ${fmtClock(r.ts)}`; feed.appendChild(div); return; }
    const b = document.createElement("div"); b.className = "chat-bubble" + (r.isMine ? " mine" : "");
    b.innerHTML = `<small>${escapeHtml(r.sender)} · ${fmtClock(r.ts)}</small><span>${escapeHtml(r.text)}</span>`;
    feed.appendChild(b);
  });
  feed.scrollTop = feed.scrollHeight;
}
document.getElementById("clearChatBtn").onclick = () => { state.party.reactions = []; renderChatFeed(); };

function renderPartyPlaylist() {
  const box = document.getElementById("partyPlaylistBox");
  document.getElementById("pQueueCount").textContent = String(state.queue.length);
  if (!state.queue.length) { box.innerHTML = `<p style="font-size:0.76rem;color:var(--muted);">Playlist empty. Search songs to add!</p>`; return; }
  box.innerHTML = "";
  state.queue.slice(0, 25).forEach((tr, i) => {
    const playing = i === state.idx;
    const row = document.createElement("div"); row.className = "pending-item";
    if (playing) row.style.borderColor = "var(--accent)";
    row.innerHTML = `
      <span class="mono" style="font-size:0.7rem;color:${playing ? 'var(--accent)' : 'var(--muted)'};width:18px;text-align:center;">${playing ? '▶' : i + 1}</span>
      <div class="pending-item-meta"><strong style="color:${playing ? 'var(--accent)' : 'var(--text)'}">${escapeHtml(tr.title)}</strong><span>${escapeHtml(tr.artist)}</span></div>
      ${playing ? `<span class="badge">LIVE</span>` : ""}
    `;
    if (state.party.isHost) { row.style.cursor = "pointer"; row.onclick = () => playTrackAt(i); }
    box.appendChild(row);
  });
}

function renderPendingRequestsBox() {
  const p = state.party, list = document.getElementById("pendingList"), reqBtn = document.getElementById("pReqTabBtn");
  document.getElementById("pReqCount").textContent = String(p.pendingRequests.length);
  reqBtn.classList.toggle("hidden", !p.isHost);
  const mobBadge = document.getElementById("mobilePartyBadge"), sideBadge = document.getElementById("sidePartyBadge");
  if (!p.active) { mobBadge.classList.add("hidden"); sideBadge.classList.add("hidden"); return; }
  const bTxt = (p.isHost && p.pendingRequests.length > 0) ? String(p.pendingRequests.length) : "•";
  mobBadge.textContent = bTxt; mobBadge.classList.remove("hidden");
  sideBadge.textContent = bTxt; sideBadge.classList.remove("hidden");
  if (!p.isHost) return;
  if (!p.pendingRequests.length) { list.innerHTML = `<p style="font-size:0.75rem;color:var(--muted);">No pending requests yet. Guests can suggest songs anytime.</p>`; return; }
  list.innerHTML = "";
  p.pendingRequests.forEach(req => {
    const row = document.createElement("div"); row.className = "pending-item";
    row.innerHTML = `
      <div class="pending-item-meta"><strong>${escapeHtml(req.track.title)}</strong><span>${escapeHtml(req.track.artist || "Track")} • by ${escapeHtml(req.sender)}</span></div>
      <button class="btn primary" style="padding:4px 9px;font-size:0.7rem;" type="button">▶ Play</button>
      <button class="btn" style="padding:4px 8px;font-size:0.7rem;" type="button">+ Queue</button>
      <button class="btn danger" style="padding:4px 7px;font-size:0.7rem;" type="button">✕</button>
    `;
    const [playB, qB, rejB] = row.querySelectorAll("button");
    playB.onclick = async () => {
      p.pendingRequests = p.pendingRequests.filter(x => x.id !== req.id); renderPendingRequestsBox();
      postToParty({ type: "reaction", room: p.code, senderId: peerId, sender: p.nick, text: `approved '${req.track.title}' (by ${req.sender})`, kind: "system", sentAtMs: Date.now() });
      await playRemotePayloadTrack(req.track, 0, true, false);
    };
    qB.onclick = async () => { p.pendingRequests = p.pendingRequests.filter(x => x.id !== req.id); renderPendingRequestsBox(); await enqueueRemotePayloadTrack(req.track, req.sender); };
    rejB.onclick = () => { p.pendingRequests = p.pendingRequests.filter(x => x.id !== req.id); renderPendingRequestsBox(); };
    list.appendChild(row);
  });
}

// Live WebRTC Audio
const RTC_ICE = { iceServers: [{ urls: "stun:stun.l.google.com:19302" }, { urls: "stun:stun1.l.google.com:19302" }] };
function updateLiveAudioUi() {
  const p = state.party, canJoin = p.active && (p.isHost || p.liveAudioAllowed);
  const hBtn = document.getElementById("hostLiveAudioBtn");
  hBtn.classList.toggle("hidden", !p.isHost); hBtn.textContent = p.liveAudioAllowed ? "Audio: ON" : "Audio: OFF"; hBtn.classList.toggle("primary", p.liveAudioAllowed);
  document.getElementById("liveAudioJoinBtn").classList.toggle("hidden", !canJoin);
  document.getElementById("liveAudioJoinBtn").textContent = state.rtc.joined ? "Leave Audio" : "🎙️ Join Audio";
  document.getElementById("liveAudioJoinBtn").classList.toggle("danger", state.rtc.joined);
  document.getElementById("liveAudioJoinBtn").classList.toggle("primary", !state.rtc.joined);
  document.getElementById("liveAudioMuteBtn").classList.toggle("hidden", !state.rtc.joined);
  document.getElementById("liveAudioMuteBtn").textContent = state.rtc.muted ? "🔇 Unmute" : "🎙️ Mute";
  document.getElementById("liveAudioLabel").textContent = state.rtc.joined
    ? `🎙️ Live Audio Active (${state.rtc.peers.size} peer${state.rtc.peers.size === 1 ? "" : "s"} • Song Softened)`
    : canJoin ? "🎙️ Live Audio Room Open — Tap Join to talk!"
      : p.isHost ? "🔒 Live Audio Locked (Tap Audio: OFF to unlock)" : "🔒 Live Audio OFF (Host locks mic) • Chat Ready";
}
function sendRtcSignal(sig) { if (!state.party.active) return; sig.room = state.party.code; sig.from = peerId; postToParty({ type: "rtc", room: state.party.code, senderId: peerId, signal: sig }); }
function closeRtcPeer(id) { const pc = state.rtc.peers.get(id); if (pc) { try { pc.close(); } catch (_) {} state.rtc.peers.delete(id); } document.getElementById("rtc_a_" + id)?.remove(); updateLiveAudioUi(); }
function createRtcPeer(remoteId) {
  if (state.rtc.peers.has(remoteId)) return state.rtc.peers.get(remoteId);
  const pc = new RTCPeerConnection(RTC_ICE); state.rtc.peers.set(remoteId, pc);
  if (state.rtc.localStream) state.rtc.localStream.getTracks().forEach(t => pc.addTrack(t, state.rtc.localStream));
  pc.onicecandidate = (e) => { if (e.candidate) sendRtcSignal({ action: "ice", to: remoteId, candidate: e.candidate }); };
  pc.ontrack = (e) => {
    let el = document.getElementById("rtc_a_" + remoteId);
    if (!el) { el = document.createElement("audio"); el.id = "rtc_a_" + remoteId; el.autoplay = true; el.playsInline = true; document.getElementById("rtcRemoteAudios").appendChild(el); }
    el.srcObject = e.streams[0]; el.play().catch(() => {}); updateLiveAudioUi();
  };
  pc.onconnectionstatechange = () => { if (["failed", "closed", "disconnected"].includes(pc.connectionState)) closeRtcPeer(remoteId); };
  return pc;
}
async function handleRtcSignal(sig) {
  if (!state.rtc.joined || !sig || sig.from === peerId) return;
  if (sig.to && sig.to !== peerId) return;
  const from = sig.from;
  try {
    if (sig.action === "hello") {
      const pc = createRtcPeer(from);
      if (peerId < from) { const o = await pc.createOffer(); await pc.setLocalDescription(o); sendRtcSignal({ action: "offer", to: from, sdp: o }); }
      else sendRtcSignal({ action: "hello-ack", to: from });
    } else if (sig.action === "hello-ack" && peerId < from) {
      const pc = createRtcPeer(from); const o = await pc.createOffer(); await pc.setLocalDescription(o); sendRtcSignal({ action: "offer", to: from, sdp: o });
    } else if (sig.action === "offer") {
      const pc = createRtcPeer(from); await pc.setRemoteDescription(new RTCSessionDescription(sig.sdp));
      const a = await pc.createAnswer(); await pc.setLocalDescription(a); sendRtcSignal({ action: "answer", to: from, sdp: a });
    } else if (sig.action === "answer") { const pc = state.rtc.peers.get(from); if (pc) await pc.setRemoteDescription(new RTCSessionDescription(sig.sdp)); }
    else if (sig.action === "ice" && sig.candidate) { const pc = createRtcPeer(from); await pc.addIceCandidate(new RTCIceCandidate(sig.candidate)).catch(() => {}); }
    else if (sig.action === "bye") { closeRtcPeer(from); }
  } catch (_) {}
}
async function joinLiveAudioWeb() {
  if (state.rtc.joined) return;
  try {
    const stream = await navigator.mediaDevices.getUserMedia({ audio: { echoCancellation: true, noiseSuppression: true, autoGainControl: true } });
    state.rtc.localStream = stream; state.rtc.joined = true; state.rtc.muted = false; setVoiceDucking(true); sendRtcSignal({ action: "hello" }); updateLiveAudioUi();
  } catch (_) { alert("Mic access unavailable or denied — Party Chat & Song Sync still work cleanly!"); }
}
function leaveLiveAudioWeb() {
  if (state.rtc.joined) try { sendRtcSignal({ action: "bye" }); } catch (_) {}
  Array.from(state.rtc.peers.keys()).forEach(closeRtcPeer);
  if (state.rtc.localStream) { state.rtc.localStream.getTracks().forEach(t => t.stop()); state.rtc.localStream = null; }
  state.rtc.joined = false; state.rtc.muted = false; setVoiceDucking(false); updateLiveAudioUi();
}
document.getElementById("liveAudioJoinBtn").onclick = () => state.rtc.joined ? leaveLiveAudioWeb() : joinLiveAudioWeb();
document.getElementById("liveAudioMuteBtn").onclick = () => {
  if (!state.rtc.joined || !state.rtc.localStream) return;
  state.rtc.muted = !state.rtc.muted; state.rtc.localStream.getAudioTracks().forEach(t => { t.enabled = !state.rtc.muted; }); updateLiveAudioUi();
};
document.getElementById("hostLiveAudioBtn").onclick = () => {
  if (!state.party.isHost) return;
  state.party.liveAudioAllowed = !state.party.liveAudioAllowed;
  if (!state.party.liveAudioAllowed && state.rtc.joined) leaveLiveAudioWeb();
  const cid = "sys_" + Date.now(); state.seenIds.add(cid);
  const txt = state.party.liveAudioAllowed ? "unlocked Live Audio Chat 🎙️" : "locked Live Audio Chat 🔒";
  pushChatFeed({ id: cid, sender: state.party.nick, text: txt, kind: "system", ts: Date.now() });
  postToParty({ type: "reaction", room: state.party.code, senderId: peerId, sender: state.party.nick, text: txt, kind: "system", clientId: cid, sentAtMs: Date.now() });
  broadcastPartyState(); updateLiveAudioUi();
};

function updatePartyUi() {
  const p = state.party;
  document.getElementById("partySetup").classList.toggle("hidden", p.active);
  document.getElementById("partyActive").classList.toggle("hidden", !p.active);
  document.getElementById("partyStatusBadge").textContent = p.active ? `LIVE #${p.code}` : "OFFLINE";
  document.getElementById("suggestHeroBtn").classList.toggle("hidden", !p.active || p.isHost || state.idx < 0);
  if (p.active) {
    document.getElementById("copyCurrentPartyLinkBtn").dataset.copyLink = `https://${REPO_OWNER}.github.io/${REPO_NAME}/?party=${p.code}#party`;
    document.getElementById("partyCodeDisplay").textContent = `#${p.code}`;
    document.getElementById("partyMembersText").textContent = `${Math.max(1, p.members.size)} online • ${p.isHost ? "Host" : `Synced (${p.hostName})`}`;
    document.getElementById("pHostCtrls").classList.toggle("hidden", !p.isHost);
    document.getElementById("pSeekRange").disabled = !p.isHost;
    document.getElementById("pResyncBtn").classList.toggle("hidden", p.isHost);
    updateLiveAudioUi(); renderPartyPlaylist(); renderChatFeed();
  }
  renderPendingRequestsBox(); renderTrackRows("trackList", state.discoverList); updateSyncUnlockBanner();
}

function enqueuePendingSuggestion(req) {
  const p = state.party;
  if (p.pendingRequests.some(x => x.id === req.id || (x.track.title.toLowerCase() === req.track.title.toLowerCase() && x.sender.toLowerCase() === req.sender.toLowerCase()))) return;
  p.pendingRequests.push(req); if (p.pendingRequests.length > 20) p.pendingRequests = p.pendingRequests.slice(-20);
  renderPendingRequestsBox();
}

async function runPartySongSearch(forced = null) {
  const inp = document.getElementById("partySongQuery"), box = document.getElementById("partySearchResults");
  const q = (forced || inp.value).trim(); if (q.length < 2) return;
  box.innerHTML = `<span style="font-size:0.75rem;color:var(--muted);">Searching tracks...</span>`;
  const results = await searchUnifiedTracks(q, 8);
  if (!results.length) { box.innerHTML = `<span style="font-size:0.75rem;color:var(--muted);">No tracks found for '${escapeHtml(q)}'</span>`; return; }
  box.innerHTML = "";
  results.forEach(tr => {
    const item = document.createElement("div"); item.className = "pending-item";
    item.innerHTML = `
      <img src="${tr.img || 'icon.png'}" style="width:36px;height:36px;border-radius:8px;object-fit:cover;" onerror="this.src='icon.png'" />
      <div class="pending-item-meta"><strong>${escapeHtml(tr.title)}</strong><span>${escapeHtml(tr.artist)}</span></div>
      ${state.party.isHost ? `<button class="btn" style="padding:4px 8px;font-size:0.7rem;" type="button">+ Queue</button>` : ""}
      <button class="btn primary" style="padding:4px 10px;font-size:0.71rem;" type="button">${state.party.isHost ? "▶ Play" : "♪ Suggest"}</button>
    `;
    const btns = item.querySelectorAll("button");
    if (state.party.isHost) { btns[0].onclick = () => sendTrackSuggestion(tr, true); btns[1].onclick = () => sendTrackSuggestion(tr, false); }
    else { btns[0].onclick = () => { sendTrackSuggestion(tr, false); btns[0].textContent = "Sent ✓"; btns[0].disabled = true; }; }
    box.appendChild(item);
  });
}
document.getElementById("partySongSearchBtn").onclick = () => runPartySongSearch();
document.getElementById("partySongQuery").onkeydown = (e) => { if (e.key === "Enter") runPartySongSearch(); };
document.getElementById("pResyncBtn").onclick = async () => { unlockBrowserMedia(); await pollPartySnapshot(state.party.code, "20m"); if (state.party.lastRemotePacket) await handleRemotePartyState(state.party.lastRemotePacket, true); };

async function pollPartySnapshot(code, sinceWin = "2m") {
  try {
    const resp = await fetch(`https://ntfy.sh/dotmelo_party_v1_${code}/json?poll=1&since=${sinceWin}`);
    if (!resp.ok) return false;
    const txt = await resp.text();
    let newestState = null, newestSeq = 0;
    for (const line of txt.split(/\r?\n/)) {
      if (!line.trim()) continue;
      try {
        const outer = JSON.parse(line);
        if (outer.event !== "message" || !outer.message) continue;
        if (outer.id && state.seenIds.has(outer.id)) continue;
        if (outer.id) state.seenIds.add(outer.id);
        const payload = JSON.parse(outer.message);
        if (payload.room !== code) continue;
        if (payload.clientId && state.seenIds.has(payload.clientId)) continue;
        if (payload.clientId) state.seenIds.add(payload.clientId);
        const isMine = payload.senderId === peerId;

        if (payload.type === "rtc" && !isMine) await handleRtcSignal(payload.signal);
        else if (payload.type === "reaction") {
          if (payload.sender) state.party.members.add(payload.sender);
          pushChatFeed({ id: payload.clientId || outer.id || String(payload.sentAtMs), sender: payload.sender || "Friend", text: payload.text || "", kind: payload.kind || "chat", isMine, ts: payload.sentAtMs });
        } else if (payload.type === "request" && state.party.isHost && !isMine && payload.track) {
          if (payload.sender) state.party.members.add(payload.sender);
          pushChatFeed({ id: "req_" + (outer.id || Date.now()), sender: payload.sender || "Guest", text: `suggested '${payload.track.title}' — waiting approval`, kind: "system", ts: Date.now() });
          enqueuePendingSuggestion({ id: outer.id || String(Date.now()), sender: payload.sender || "Guest", track: payload.track });
        } else if (payload.type === "state" && !state.party.isHost && !isMine) {
          const s = payload.seq || payload.sentAtMs || 0;
          if (s >= newestSeq) { newestSeq = s; newestState = payload; }
        }
      } catch (_) {}
    }
    if (newestState) { await handleRemotePartyState(newestState); return true; }
  } catch (_) {}
  return false;
}

function connectPartyWs(code) {
  if (state.party.ws) try { state.party.ws.close(); } catch (_) {}
  state.party.wsOpen = false;
  const ws = new WebSocket(`wss://ntfy.sh/dotmelo_party_v1_${code}/ws?since=15s`);
  state.party.ws = ws; ws.onopen = () => { state.party.wsOpen = true; };
  ws.onmessage = async (ev) => {
    try {
      const outer = JSON.parse(ev.data);
      if (outer.event !== "message" || !outer.message) return;
      if (outer.id && state.seenIds.has(outer.id)) return;
      if (outer.id) state.seenIds.add(outer.id);
      const payload = JSON.parse(outer.message);
      if (payload.room !== state.party.code) return;
      if (payload.clientId && state.seenIds.has(payload.clientId)) return;
      if (payload.clientId) state.seenIds.add(payload.clientId);
      const isMine = payload.senderId === peerId;

      if (payload.type === "rtc" && !isMine) await handleRtcSignal(payload.signal);
      else if (payload.type === "reaction") {
        if (payload.sender) state.party.members.add(payload.sender);
        pushChatFeed({ id: payload.clientId || outer.id || String(payload.sentAtMs), sender: payload.sender || "Friend", text: payload.text || "", kind: payload.kind || "chat", isMine, ts: payload.sentAtMs });
        if (state.party.isHost && !isMine && (String(payload.text || "").toLowerCase().includes("joined") || String(payload.text || "").toLowerCase().includes("synced"))) broadcastPartyState();
        updatePartyUi();
      } else if (payload.type === "request" && state.party.isHost && !isMine && payload.track) {
        if (payload.sender) state.party.members.add(payload.sender);
        pushChatFeed({ id: "req_" + (outer.id || Date.now()), sender: payload.sender || "Guest", text: `suggested '${payload.track.title}' — waiting approval`, kind: "system", ts: Date.now() });
        enqueuePendingSuggestion({ id: outer.id || `${Date.now()}`, sender: payload.sender || "Guest", track: payload.track });
      } else if (payload.type === "state" && !state.party.isHost && !isMine) { await handleRemotePartyState(payload); }
    } catch (_) {}
  };
  ws.onerror = () => { state.party.wsOpen = false; try { ws.close(); } catch (_) {} };
  ws.onclose = () => { state.party.wsOpen = false; if (state.party.active && state.party.code === code) setTimeout(() => { if (state.party.active && state.party.code === code) connectPartyWs(code); }, 3200); };
}

function extractYtId(url = "", id = "") {
  const m = String(url).match(/(?:v=|youtu\.be\/|shorts\/)([A-Za-z0-9_-]{11})/);
  if (m) return m[1];
  if (String(id).startsWith("yt_") && id.length === 14) return id.slice(3);
  return "";
}
function normalizeRemoteTrack(tr) {
  let vid = extractYtId(tr.yt, tr.id);
  let directUrl = (!state.isLocalDesktop && tr.url && !String(tr.url).includes("googlevideo.com") && !String(tr.url).includes("saavncdn.com")) ? tr.url : (state.isLocalDesktop ? tr.url : "");
  return {
    id: tr.id || (vid ? "yt_" + vid : "party_" + Math.abs((tr.title || "").split("").reduce((a, b) => ((a << 5) - a + b.charCodeAt(0)) | 0, 0))),
    youtubeId: vid, title: tr.title, artist: tr.artist || "Party Track", album: tr.album || "Party Sync",
    dur: tr.dur || 0, img: tr.img || (vid ? `https://i.ytimg.com/vi/${vid}/hqdefault.jpg` : "icon.png"),
    streamUrl: directUrl || "", stag: "PARTY SYNC"
  };
}
async function enqueueRemotePayloadTrack(tr, sender) {
  const mapped = normalizeRemoteTrack(tr);
  if (!mapped.youtubeId && !mapped.streamUrl) {
    const hits = await searchUnifiedTracks(`${tr.title} ${(tr.artist || "").split(",")[0]}`, 2);
    if (hits.length) { mapped.youtubeId = hits[0].youtubeId || ""; if (!mapped.youtubeId && hits[0].streamUrl) mapped.streamUrl = hits[0].streamUrl; }
  }
  if (!state.queue.some(x => x.id === mapped.id)) state.queue.push(mapped);
  updateLibraryCounts(); renderPartyPlaylist();
  postToParty({ type: "reaction", room: state.party.code, senderId: peerId, sender: state.party.nick, text: `added '${mapped.title}' to playlist (by ${sender})`, kind: "system", sentAtMs: Date.now() });
  broadcastPartyState();
}
async function playRemotePayloadTrack(tr, targetPos, shouldPlay, skipBroadcast = true, syncedList = null, syncedIdx = 0) {
  const myToken = ++state.party.syncToken; const resolveStart = Date.now();
  const resolvedTrack = normalizeRemoteTrack(tr);
  if (!resolvedTrack.streamUrl && !resolvedTrack.youtubeId) {
    const hits = await searchUnifiedTracks(`${tr.title} ${(tr.artist || "").split(",")[0]}`, 3);
    if (hits.length) { resolvedTrack.youtubeId = hits[0].youtubeId || ""; if (!resolvedTrack.youtubeId && hits[0].streamUrl) resolvedTrack.streamUrl = hits[0].streamUrl; }
  }
  if (myToken !== state.party.syncToken) return;
  const resolveElapsedSec = shouldPlay ? Math.min(15, (Date.now() - resolveStart) / 1000) : 0;
  const finalPos = Math.max(0, (targetPos || 0) + resolveElapsedSec);
  let nextQ = Array.isArray(syncedList) && syncedList.length ? syncedList.map(normalizeRemoteTrack) : [resolvedTrack];
  let targetIdx = nextQ.findIndex(x => x.id === resolvedTrack.id || x.title.toLowerCase() === resolvedTrack.title.toLowerCase());
  if (targetIdx >= 0) nextQ[targetIdx] = resolvedTrack; else { nextQ.splice(Math.min(syncedIdx, nextQ.length), 0, resolvedTrack); targetIdx = nextQ.indexOf(resolvedTrack); }
  state.queue = nextQ;
  await playTrackAt(targetIdx, finalPos, shouldPlay, skipBroadcast);
}
async function handleRemotePartyState(payload, forceResync = false) {
  const seq = payload.seq || payload.sentAtMs || 0;
  if (!forceResync && seq > 0 && seq <= state.party.lastAppliedSeq) return;
  if (seq > 0) state.party.lastAppliedSeq = seq;
  state.party.lastRemotePacket = payload;
  if (payload.hostName) { state.party.hostName = payload.hostName; state.party.members.add(payload.hostName); }
  const allowed = !!(payload.liveAudioAllowed ?? payload.voiceEnabled);
  if (state.party.liveAudioAllowed !== allowed) { state.party.liveAudioAllowed = allowed; if (!allowed && state.rtc.joined) leaveLiveAudioWeb(); }
  if (Array.isArray(payload.queue) && payload.queue.length) {
    const mappedQ = payload.queue.map(normalizeRemoteTrack);
    if (mappedQ.map(x => x.id).join(",") !== state.queue.map(x => x.id).join(",") && state.queue[state.idx]) {
      state.queue = mappedQ; const activeId = payload.track?.id || state.queue[state.idx]?.id;
      const ni = state.queue.findIndex(x => x.id === activeId); if (ni >= 0) state.idx = ni;
    }
  }
  updatePartyUi();
  const tr = payload.track; if (!tr || !tr.title) return;
  const targetPos = ((payload.posMs || 0) + (payload.isPlaying ? Math.min(120000, Math.max(0, Date.now() - (payload.sentAtMs || Date.now()))) : 0)) / 1000;
  const cur = state.queue[state.idx];
  const same = !forceResync && cur && cur.title.toLowerCase() === tr.title.toLowerCase();
  if (!same) await playRemotePayloadTrack(tr, targetPos, !!payload.isPlaying, true, payload.queue, payload.queueIdx || 0);
  else {
    const snap = getCurrentPlaybackSnapshot();
    if (!!payload.isPlaying !== snap.isPlaying) {
      if (state.activeEngine === "yt" && state.ytPlayer) payload.isPlaying ? state.ytPlayer.playVideo() : state.ytPlayer.pauseVideo();
      else payload.isPlaying ? audioEl.play().catch(() => { state.party.autoplayBlocked = true; updateSyncUnlockBanner(); }) : audioEl.pause();
    }
    if (Math.abs((snap.cur || 0) - targetPos) > 2.4) seekUnified(targetPos);
  }
}

async function postToParty(obj) {
  if (!state.party.active) return false;
  try {
    const res = await fetch(`https://ntfy.sh/dotmelo_party_v1_${state.party.code}`, { method: "POST", headers: { "Content-Type": "text/plain; charset=utf-8" }, body: JSON.stringify(obj) });
    return res.ok;
  } catch (_) { return false; }
}
function broadcastPartyState() {
  const p = state.party; if (!p.active || !p.isHost) return;
  const tr = state.queue[state.idx]; const { cur, isPlaying } = getCurrentPlaybackSnapshot();
  const start = state.queue.length <= 25 ? 0 : Math.max(0, Math.min(state.queue.length - 25, state.idx - 4));
  const slice = state.queue.slice(start, start + 25).map(t => ({
    id: t.id, title: t.title, artist: t.artist, album: t.album || "", dur: t.dur || 0, img: t.img || "",
    yt: t.youtubeId ? `https://www.youtube.com/watch?v=${t.youtubeId}` : "", url: t.streamUrl || "", stag: t.stag || "Web"
  }));
  const ytUrl = tr?.youtubeId ? `https://www.youtube.com/watch?v=${tr.youtubeId}` : "";
  postToParty({
    type: "state", room: p.code, senderId: peerId, hostName: p.nick, djOpen: false,
    liveAudioAllowed: p.liveAudioAllowed, seq: Date.now(), isPlaying, posMs: Math.round((cur || 0) * 1000), sentAtMs: Date.now(),
    queueIdx: Math.max(0, state.idx - start), queue: slice,
    track: tr ? { id: tr.id, title: tr.title, artist: tr.artist, album: tr.album || "", dur: tr.dur || 0, img: tr.img || "", yt: ytUrl, url: tr.streamUrl || "", stag: tr.stag || "Web" } : null
  });
}

async function joinPartyByCode(rawCode) {
  const code = String(rawCode || "").replace(/\D/g, ""); if (code.length !== 4) return false;
  const nick = document.getElementById("nickInput").value.trim() || (isPhoneUa ? "Mobile" : "Laptop");
  leaveLiveAudioWeb(); clearInterval(state.party.timer); clearInterval(state.party.pollTimer); state.seenIds.clear();
  state.party = {
    active: true, code, isHost: false, liveAudioAllowed: false, nick, hostName: "Host",
    ws: null, wsOpen: false, lastAppliedSeq: 0, timer: null, pollTimer: null, activeSubTab: "chat",
    reactions: [], members: new Set([nick]), pendingRequests: [], syncToken: 0, lastRemotePacket: null, autoplayBlocked: false
  };
  document.getElementById("codeInput").value = code; updatePartyUi();
  await pollPartySnapshot(code, "20m"); connectPartyWs(code);
  state.party.pollTimer = setInterval(() => { if (state.party.active && (!state.party.wsOpen || state.idx < 0)) pollPartySnapshot(code, "2m"); }, 3600);
  const cid = "join_" + peerId + "_" + Date.now(); state.seenIds.add(cid);
  pushChatFeed({ id: cid, sender: nick, text: "joined the party 🎧", kind: "system", ts: Date.now() });
  postToParty({ type: "reaction", room: code, senderId: peerId, sender: nick, text: "joined the party 🎧", kind: "system", clientId: cid, sentAtMs: Date.now() });
  return true;
}

document.getElementById("hostPartyBtn").onclick = () => {
  unlockBrowserMedia(); leaveLiveAudioWeb(); clearInterval(state.party.timer); clearInterval(state.party.pollTimer);
  const code = String(Math.floor(1000 + Math.random() * 9000));
  const nick = document.getElementById("nickInput").value.trim() || (isPhoneUa ? "Mobile" : "Laptop");
  state.seenIds.clear();
  state.party = {
    active: true, code, isHost: true, liveAudioAllowed: false, nick, hostName: nick,
    ws: null, wsOpen: false, lastAppliedSeq: 0, timer: null, pollTimer: null, activeSubTab: "chat",
    reactions: [], members: new Set([nick]), pendingRequests: [], syncToken: 0, lastRemotePacket: null, autoplayBlocked: false
  };
  connectPartyWs(code); broadcastPartyState();
  state.party.timer = setInterval(() => { if (state.party.active && state.party.isHost) broadcastPartyState(); }, 4500);
  state.party.pollTimer = setInterval(() => { if (state.party.active && !state.party.wsOpen) pollPartySnapshot(code, "2m"); }, 3600);
  updatePartyUi();
};
document.getElementById("joinPartyBtn").onclick = async () => { unlockBrowserMedia(); const c = document.getElementById("codeInput").value.replace(/\D/g, ""); if (c.length !== 4) return alert("Enter 4-digit Party code"); await joinPartyByCode(c); };
document.getElementById("leavePartyBtn").onclick = () => {
  leaveLiveAudioWeb(); if (state.party.ws) try { state.party.ws.close(); } catch (_) {}
  clearInterval(state.party.timer); clearInterval(state.party.pollTimer);
  state.party = { active: false, code: "", isHost: false, liveAudioAllowed: false, nick: state.party.nick, hostName: "", ws: null, wsOpen: false, lastAppliedSeq: 0, timer: null, pollTimer: null, activeSubTab: "chat", reactions: [], members: new Set(), pendingRequests: [], syncToken: 0, lastRemotePacket: null, autoplayBlocked: false };
  updatePartyUi();
};
document.getElementById("copyInviteBtn").onclick = () => {
  navigator.clipboard?.writeText(`https://${REPO_OWNER}.github.io/${REPO_NAME}/?party=${state.party.code}#party`);
  const b = document.getElementById("copyInviteBtn"); b.textContent = "Copied ✓"; setTimeout(() => b.textContent = "↗ Copy Invite", 1600);
};
async function sendChatMsg(customText = null) {
  const inp = document.getElementById("chatInput");
  const msg = String(customText !== null ? customText : inp.value).trim();
  if (!msg || !state.party.active) return;
  if (customText === null) inp.value = "";
  const now = Date.now(), cid = "c_" + peerId + "_" + now; state.seenIds.add(cid);
  pushChatFeed({ id: cid, sender: state.party.nick, text: msg, kind: "chat", isMine: true, ts: now });
  const ok = await postToParty({ type: "reaction", room: state.party.code, senderId: peerId, sender: state.party.nick, text: msg, kind: "chat", clientId: cid, sentAtMs: now });
  if (!ok) pushChatFeed({ id: "err_" + now, sender: "System", text: "Message send failed (check internet)", kind: "system", ts: now });
}
document.getElementById("chatForm").addEventListener("submit", (e) => { e.preventDefault(); sendChatMsg(); });
document.getElementById("sendChatBtn").addEventListener("click", (e) => { e.preventDefault(); sendChatMsg(); });
document.getElementById("chatInput").addEventListener("keydown", (e) => { if (e.key === "Enter") { e.preventDefault(); sendChatMsg(); } });
document.querySelectorAll(".react-btn").forEach(b => { b.onclick = () => sendChatMsg(b.dataset.emoji); });

// Hero Quick Party + Catalog Search
document.getElementById("heroJoinBtn").onclick = async () => {
  unlockBrowserMedia();
  const c = document.getElementById("heroPartyInput").value.replace(/\D/g, "");
  navigateTo("party", true);
  if (c.length === 4) await joinPartyByCode(c);
};
document.getElementById("heroPartyInput").onkeydown = (e) => { if (e.key === "Enter") document.getElementById("heroJoinBtn").click(); };
document.getElementById("searchBtn").onclick = () => fetchCatalog(document.getElementById("searchInput").value.trim());
document.getElementById("searchInput").onkeydown = (e) => { if (e.key === "Enter") fetchCatalog(e.target.value.trim()); };
document.querySelectorAll("#moodChips .chip").forEach(c => {
  c.onclick = () => { document.querySelectorAll("#moodChips .chip").forEach(x => x.classList.remove("active")); c.classList.add("active"); fetchCatalog(c.dataset.q); };
});

// Showcase Lightbox, Icons & GitHub Release Hydration
const lightbox = document.getElementById("shotLightbox"), lightboxImg = document.getElementById("lightboxImg"), lightboxCaption = document.getElementById("lightboxCaption");
function closeLightbox() { lightbox.classList.remove("open"); lightbox.setAttribute("aria-hidden", "true"); }
document.querySelectorAll("[data-full-shot]").forEach(c => {
  c.onclick = () => { lightboxImg.src = c.dataset.fullShot; lightboxCaption.textContent = c.dataset.caption || ""; lightbox.classList.add("open"); lightbox.setAttribute("aria-hidden", "false"); };
});
document.getElementById("lightboxClose").onclick = closeLightbox;
lightbox.onclick = (e) => { if (e.target === lightbox) closeLightbox(); };
document.querySelectorAll(".app-icon-tile").forEach(t => {
  t.onclick = () => {
    document.querySelectorAll(".app-icon-tile").forEach(x => x.classList.remove("active")); t.classList.add("active");
    if (t.dataset.accent) { rootHtml.style.setProperty("--accent", t.dataset.accent); rootHtml.style.setProperty("--accent-soft", `${t.dataset.accent}24`); }
  };
});

async function hydrateLatestRelease() {
  try {
    const resp = await fetch(`https://api.github.com/repos/${REPO_OWNER}/${REPO_NAME}/releases/latest`);
    if (!resp.ok) return;
    const data = await resp.json(), tag = data.tag_name || "v1.2.0", assets = Array.isArray(data.assets) ? data.assets : [];
    document.getElementById("releaseVersionPill").textContent = `Latest: ${tag}`;
    const findAsset = (abi) => assets.find(a => { const n = (a.name || "").toLowerCase(); return abi.endsWith(".html") ? n.endsWith(".html") && n.includes("laptop") : n.endsWith(".apk") && n.includes(abi.toLowerCase()); });
    document.querySelectorAll("#abiDownloadGrid [data-abi]").forEach(card => {
      const a = findAsset(card.dataset.abi); const sz = card.querySelector("[data-abi-size]");
      if (a) {
        card.href = a.browser_download_url; card.setAttribute("download", a.name);
        if (sz) sz.textContent = a.name.endsWith(".html") ? "Launcher HTML ⬇" : `${(a.size / (1024 * 1024)).toFixed(1)} MB ⬇`;
      }
    });
  } catch (_) {}
}

document.getElementById("copyBuildBtn").onclick = (e) => {
  navigator.clipboard?.writeText(`git clone https://github.com/${REPO_OWNER}/${REPO_NAME}.git && cd ${REPO_NAME} && ./gradlew :app:assembleRelease`);
  e.target.textContent = "Copied ✓"; setTimeout(() => { e.target.textContent = "Copy Source Build Command"; }, 1600);
};

const shareModal = document.getElementById("shareModal");
document.getElementById("shareBtn").onclick = () => shareModal.classList.add("open");
document.getElementById("closeShareBtn").onclick = () => shareModal.classList.remove("open");
shareModal.onclick = (e) => { if (e.target === shareModal) shareModal.classList.remove("open"); };
document.querySelectorAll("[data-copy-link]").forEach(btn => {
  btn.onclick = () => { navigator.clipboard?.writeText(btn.dataset.copyLink); btn.querySelector(".badge").textContent = "Copied ✓"; setTimeout(() => btn.querySelector(".badge").textContent = "Copy", 1500); };
});

document.addEventListener("keydown", (e) => {
  if (e.key === "Escape") { closeLightbox(); shareModal.classList.remove("open"); return; }
  if (["INPUT", "TEXTAREA", "SELECT"].includes(document.activeElement?.tagName)) return;
  if (e.code === "Space") { e.preventDefault(); togglePlayPauseUnified(); }
  else if (e.code === "ArrowRight") seekUnified((getCurrentPlaybackSnapshot().cur || 0) + 10);
  else if (e.code === "ArrowLeft") seekUnified(Math.max(0, (getCurrentPlaybackSnapshot().cur || 0) - 10));
  else if (e.key === "n" || e.key === "N") onTrackEndedUnified();
  else if (e.key === "s" || e.key === "S") toggleShuffleMode();
});

// Unified SPA PWA Installer
let deferredPrompt = null;
if ("serviceWorker" in navigator && location.protocol.startsWith("http")) {
  navigator.serviceWorker.register("./sw.js", { scope: "./" }).catch(() => {});
}
window.addEventListener("beforeinstallprompt", (e) => { e.preventDefault(); deferredPrompt = e; });
async function triggerInstallPwa() {
  if (deferredPrompt) { deferredPrompt.prompt(); await deferredPrompt.userChoice; deferredPrompt = null; }
  else { alert("Install / Pin DotMelo App:\n\n• Edge/Chrome Laptop: Menu (⋮ / ⋯) → Apps → Install DotMelo\n• Mobile Chrome/Safari: Add to Home screen / Install app"); }
}
["installPwaBtn", "sideInstallBtn", "dlInstallPwaCard"].forEach(id => { document.getElementById(id).onclick = triggerInstallPwa; });

// Bootstrap SPA Routing & Initial Data
const urlParams = new URLSearchParams(location.search);
const partyParam = (urlParams.get("party") || urlParams.get("code") || "").replace(/\D/g, "");
if (partyParam.length === 4 && /Android/i.test(navigator.userAgent)) {
  const banner = document.getElementById("androidAppBanner"); banner.classList.remove("hidden");
  document.getElementById("bannerPartyTitle").textContent = `Listening Party Invite #${partyParam}`;
  document.getElementById("openAndroidAppLink").href = `intent://${REPO_OWNER}.github.io/${REPO_NAME}/?party=${partyParam}#Intent;scheme=https;package=com.dotmelo.music;S.browser_fallback_url=${encodeURIComponent(location.href)};end`;
  document.getElementById("stayWebBtn").onclick = () => { unlockBrowserMedia(); banner.classList.add("hidden"); if (state.party.lastRemotePacket) handleRemotePartyState(state.party.lastRemotePacket, true); };
}

(async () => {
  const initialHash = location.hash.replace("#", "");
  if (partyParam.length === 4) navigateTo("party", false);
  else if (VALID_ROUTES.includes(initialHash)) navigateTo(initialHash, false);
  updateLibraryCounts(); updateShuffleRepeatUi(); hydrateLatestRelease();
  await Promise.all([detectDesktopProxy(), hydrateCorsInvidiousInstances()]);
  await fetchCatalog("Trending Hindi Songs");
  if (partyParam.length === 4) await joinPartyByCode(partyParam);
})();
