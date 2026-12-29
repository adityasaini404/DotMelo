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
const LS_PROFILE = "dotmelo_user_profile_v1";
const LS_VAULT_PREFIX = "dotmelo_enc_vault_";
const MAX_NTFY_JSON_BYTES = 3150;
const textEncoder = new TextEncoder();
const loadLs = (k) => { try { return JSON.parse(localStorage.getItem(k) || "[]") || []; } catch (_) { return []; } };
const saveLs = (k, v) => { try { localStorage.setItem(k, JSON.stringify(v)); } catch (_) {} };
const AVATAR_PALETTE = ["#D71921", "#3B82F6", "#10B981", "#8B5CF6", "#F59E0B", "#EC4899"];
const SENDER_COLORS = ["#E11D48", "#2563EB", "#059669", "#9333EA", "#D97706", "#0891B2"];

function loadUserProfile() {
  try {
    const raw = JSON.parse(localStorage.getItem(LS_PROFILE) || "null");
    if (raw && raw.displayName) return raw;
  } catch (_) {}
  return { isGuest: true, handle: "", displayName: isPhoneUa ? "Mobile" : "Laptop", avatarColor: "#D71921", gistId: "" };
}
let userProfile = loadUserProfile();
function saveUserProfile(p) {
  userProfile = { ...userProfile, ...p };
  try { localStorage.setItem(LS_PROFILE, JSON.stringify(userProfile)); } catch (_) {}
  refreshAccountBadgeUi();
}
function refreshAccountBadgeUi() {
  const initial = (userProfile.displayName || "D").trim().charAt(0).toUpperCase() || "D";
  const avDot = document.getElementById("accountAvatarDot");
  if (avDot) { avDot.textContent = initial; avDot.style.background = userProfile.avatarColor || "#D71921"; }
  const lbl = document.getElementById("accountNameLabel");
  if (lbl) lbl.textContent = userProfile.isGuest ? (userProfile.displayName || "Guest") : `@${userProfile.handle}`;
  const heroG = document.getElementById("heroGreetingBadge");
  if (heroG) heroG.textContent = `HELLO ${(userProfile.displayName || "LISTENER").toUpperCase()} • DOTMELO v1.2.0`;
  const nickInp = document.getElementById("nickInput");
  if (nickInp && !state?.party?.active) nickInp.value = userProfile.displayName || nickInp.value;
}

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
  serverClockOffsetMs: 0,
  replyTo: null,
  voiceDucked: false,
  rtc: { joined: false, muted: false, localStream: null, peers: new Map() },
  party: {
    active: false, code: "", isHost: false, djOpen: false, liveAudioAllowed: false,
    nick: userProfile.displayName || (isPhoneUa ? "Mobile" : "Laptop"), hostName: "", ws: null, wsOpen: false,
    epoch: 0, seqCounter: 0, lastAppliedEpoch: 0, lastAppliedSeq: 0, rttMs: 0, syncOffsetMs: 0,
    timer: null, pollTimer: null, syncTimer: null, activeSubTab: "chat",
    reactions: [], members: new Set(), pendingRequests: [], syncToken: 0,
    lastRemotePacket: null, autoplayBlocked: false
  }
};

document.getElementById("nickInput").value = state.party.nick;
refreshAccountBadgeUi();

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
          img: `https://i.ytimg.com/vi/${it.videoId}/sddefault.jpg`, stag: "FULL HD"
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
    if (state.idx < 0) updateDynamicHeroCard(tracks[0]);
    document.getElementById("catalogMeta").textContent = `${tracks.length} Full Tracks Ready`;
    renderTrackRows("trackList", state.discoverList);
    return;
  }
  document.getElementById("trackList").innerHTML = `<p style="color:var(--muted);padding:18px;">Unable to load tracks right now. Try searching again.</p>`;
}

function updateDynamicHeroCard(tr) {
  if (!tr) return;
  const artEl = document.getElementById("heroDynamicArt");
  const tEl = document.getElementById("heroDynamicTitle");
  const aEl = document.getElementById("heroDynamicArtist");
  const ledEl = document.getElementById("heroDynamicLed");
  if (artEl) artEl.src = tr.img || (tr.youtubeId ? `https://i.ytimg.com/vi/${tr.youtubeId}/sddefault.jpg` : "icon-192.png");
  if (tEl) tEl.textContent = tr.title || "DotMelo HD Studio";
  if (aEl) aEl.textContent = tr.artist || "DotMelo Music";
  if (ledEl) ledEl.textContent = (state.idx >= 0 && state.queue[state.idx]?.id === tr.id) ? "● NOW PLAYING" : "● HD SPOTLIGHT";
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
  updateDynamicHeroCard(tr);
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

// ==================== PARTY STUDIO ENGINE (v1.2+ MILLISECOND LOCK & WHATSAPP/TELEGRAM CHAT) ====================
function serverNowMs() { return Date.now() + (state.serverClockOffsetMs || 0); }
function updateServerClockFromResp(resp) {
  try {
    const dh = resp.headers?.get?.("Date");
    if (dh) { const t = Date.parse(dh); if (!Number.isNaN(t)) state.serverClockOffsetMs = t - Date.now(); }
  } catch (_) {}
}
function shouldAcceptStatePacket(epoch, seq) {
  const curEp = state.party.lastAppliedEpoch || 0, curSq = state.party.lastAppliedSeq || 0;
  if (epoch > 0 && epoch !== curEp) return { ok: true, epoch, seq: Math.max(1, seq) };
  if (seq <= 0) return { ok: true, epoch: curEp, seq: curSq };
  return seq > curSq ? { ok: true, epoch: curEp, seq } : { ok: false, epoch: curEp, seq: curSq };
}
function senderColorFor(name) {
  let h = 0; const s = String(name || "F");
  for (let i = 0; i < s.length; i++) h = ((h << 5) - h + s.charCodeAt(i)) | 0;
  return SENDER_COLORS[Math.abs(h) % SENDER_COLORS.length];
}
function encodeCompactTrack(tr, compact = true) {
  const u = (tr.streamUrl && !String(tr.streamUrl).includes("googlevideo.com") && (!compact || String(tr.streamUrl).length <= 220)) ? tr.streamUrl : "";
  const yt = tr.youtubeId ? `https://youtu.be/${tr.youtubeId}` : (tr.yt || "");
  return {
    id: tr.id,
    title: String(tr.title || "").slice(0, 96),
    artist: String(tr.artist || "").slice(0, 72),
    dur: tr.dur || 0,
    ...(tr.img && String(tr.img).length <= 240 ? { img: tr.img } : {}),
    ...(yt ? { yt } : {}),
    ...(u ? { url: u } : {}),
    stag: String(tr.stag || "Web").slice(0, 16)
  };
}
function sendTrackSuggestion(tr, addToQueueOnly = false) {
  if (!state.party.active || !tr) return;
  if (state.party.isHost) {
    if (addToQueueOnly) { if (!state.queue.some(x => x.id === tr.id)) state.queue.push(tr); updateLibraryCounts(); renderPartyPlaylist(); broadcastPartyState(true); }
    else { state.queue = [tr, ...state.queue.filter(x => x.id !== tr.id)]; playTrackAt(0); }
    return;
  }
  const cid = "req_" + peerId + "_" + Date.now();
  state.seenIds.add(cid);
  postToParty({
    type: "request", room: state.party.code, senderId: peerId, sender: state.party.nick,
    clientId: cid, queueOnly: !!addToQueueOnly, sentAtMs: serverNowMs(), track: encodeCompactTrack(tr, true)
  });
  pushChatFeed({ id: cid, sender: state.party.nick, text: `suggested '${tr.title}' — waiting approval`, kind: "system", ts: serverNowMs() });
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
  if (state.party.reactions.length > 80) state.party.reactions = state.party.reactions.slice(0, 80);
  renderChatFeed();
}
function setReplyTarget(r) {
  state.replyTo = r || null;
  const bar = document.getElementById("pReplyBanner"), txt = document.getElementById("pReplyText");
  if (!r) { bar.classList.add("hidden"); return; }
  txt.textContent = `↩ Replying to ${r.sender}: ${r.text}`;
  bar.classList.remove("hidden");
  document.getElementById("chatInput").focus();
}
document.getElementById("pReplyCancelBtn").onclick = () => setReplyTarget(null);
document.getElementById("pEmojiToggleBtn").onclick = () => document.getElementById("pEmojiTray").classList.toggle("hidden");
document.getElementById("pAttachSongBtn").onclick = () => switchPartySubTab("suggest");

function renderChatFeed() {
  const feed = document.getElementById("partyFeed");
  if (!state.party.reactions.length) { feed.innerHTML = `<div class="chat-system">Say hi! WhatsApp/Telegram-style chat &amp; song suggestions sync live.</div>`; return; }
  feed.innerHTML = "";
  const ordered = state.party.reactions.slice(0, 60).slice().reverse();
  ordered.forEach((r, idx) => {
    if (r.kind === "system") {
      const div = document.createElement("div"); div.className = "chat-system";
      div.textContent = `${r.sender} ${r.text} • ${fmtClock(r.ts)}`;
      feed.appendChild(div); return;
    }
    if (r.kind === "song_request" && r.songTrack && state.party.isHost) {
      const card = document.createElement("div"); card.className = "chat-song-card";
      card.innerHTML = `
        <span class="mono" style="font-size:0.62rem;color:var(--accent);font-weight:700;">🎵 SUGGESTION BY ${escapeHtml(r.sender.toUpperCase())}</span>
        <div style="display:flex;align-items:center;gap:8px;">
          <img src="${r.songTrack.img || 'icon.png'}" style="width:36px;height:36px;border-radius:8px;object-fit:cover;" onerror="this.src='icon.png'" />
          <div class="pending-item-meta"><strong>${escapeHtml(r.songTrack.title)}</strong><span>${escapeHtml(r.songTrack.artist || "Track")}</span></div>
        </div>
        <div style="display:flex;gap:5px;">
          <button class="btn primary" style="flex:1;justify-content:center;padding:4px 8px;font-size:0.7rem;" type="button">▶ Play Now</button>
          <button class="btn" style="flex:1;justify-content:center;padding:4px 8px;font-size:0.7rem;" type="button">+ Queue</button>
          <button class="btn danger" style="padding:4px 9px;font-size:0.7rem;" type="button">✕</button>
        </div>
      `;
      const [pB, qB, xB] = card.querySelectorAll("button");
      pB.onclick = () => approvePendingRequestById(r.requestId, false);
      qB.onclick = () => approvePendingRequestById(r.requestId, true);
      xB.onclick = () => rejectPendingRequestById(r.requestId);
      feed.appendChild(card); return;
    }
    const prev = ordered[idx - 1];
    const showHeader = !r.isMine && (!prev || prev.kind !== "chat" || prev.sender !== r.sender);
    const sCol = senderColorFor(r.sender);
    const row = document.createElement("div"); row.className = "chat-row" + (r.isMine ? " mine" : "");
    if (!r.isMine) {
      const av = document.createElement("div"); av.className = "chat-avatar";
      if (showHeader) { av.style.background = sCol; av.textContent = (r.sender || "F").charAt(0).toUpperCase(); }
      else { av.style.visibility = "hidden"; }
      row.appendChild(av);
    }
    const b = document.createElement("div"); b.className = "chat-bubble" + (r.isMine ? " mine" : "");
    const replyHtml = r.replyToText ? `<div class="chat-reply-quote"><strong>${escapeHtml(r.replyToSender || "Reply")}</strong>${escapeHtml(r.replyToText)}</div>` : "";
    const senderHtml = showHeader ? `<span class="chat-sender" style="color:${sCol}">${escapeHtml(r.sender)}${r.sender === state.party.hostName ? " • HOST" : ""}</span>` : "";
    b.innerHTML = `${senderHtml}${replyHtml}<span>${escapeHtml(r.text)}</span><span class="chat-meta-ts">${fmtClock(r.ts)}${r.isMine ? " ✓✓" : ""}</span>`;
    b.onclick = () => setReplyTarget(r);
    row.appendChild(b);
    feed.appendChild(row);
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

async function approvePendingRequestById(reqId, addToQueueOnly) {
  const p = state.party, req = p.pendingRequests.find(x => x.id === reqId);
  if (!req || !p.isHost) return;
  p.pendingRequests = p.pendingRequests.filter(x => x.id !== reqId);
  p.reactions = p.reactions.filter(x => !(x.kind === "song_request" && x.requestId === reqId));
  renderPendingRequestsBox(); renderChatFeed();
  if (addToQueueOnly) await enqueueRemotePayloadTrack(req.track, req.sender);
  else {
    postToParty({ type: "reaction", room: p.code, senderId: peerId, sender: p.nick, text: `approved & played '${req.track.title}' (by ${req.sender})`, kind: "system", sentAtMs: serverNowMs() });
    await playRemotePayloadTrack(req.track, 0, true, false);
  }
}
function rejectPendingRequestById(reqId) {
  const p = state.party;
  p.pendingRequests = p.pendingRequests.filter(x => x.id !== reqId);
  p.reactions = p.reactions.filter(x => !(x.kind === "song_request" && x.requestId === reqId));
  renderPendingRequestsBox(); renderChatFeed();
}

function renderPendingRequestsBox() {
  const p = state.party, list = document.getElementById("pendingList"), reqBtn = document.getElementById("pReqTabBtn");
  document.getElementById("pReqCount").textContent = String(p.pendingRequests.length);
  reqBtn.classList.toggle("hidden", !p.isHost);
  const alertBar = document.getElementById("pHostAlertBanner");
  if (p.isHost && p.pendingRequests.length > 0 && p.activeSubTab !== "requests") {
    const latest = p.pendingRequests[p.pendingRequests.length - 1];
    alertBar.classList.remove("hidden");
    document.getElementById("pHostAlertText").textContent = `🎵 ${latest.sender} suggested '${latest.track.title}'`;
    document.getElementById("pHostAlertPlayBtn").onclick = () => approvePendingRequestById(latest.id, false);
    document.getElementById("pHostAlertQueueBtn").onclick = () => approvePendingRequestById(latest.id, true);
  } else alertBar.classList.add("hidden");

  const mobBadge = document.getElementById("mobilePartyBadge"), sideBadge = document.getElementById("sidePartyBadge");
  if (!p.active) { mobBadge.classList.add("hidden"); sideBadge.classList.add("hidden"); return; }
  const bTxt = (p.isHost && p.pendingRequests.length > 0) ? String(p.pendingRequests.length) : "•";
  mobBadge.textContent = bTxt; mobBadge.classList.remove("hidden");
  sideBadge.textContent = bTxt; sideBadge.classList.remove("hidden");
  if (!p.isHost) return;
  if (!p.pendingRequests.length) { list.innerHTML = `<p style="font-size:0.75rem;color:var(--muted);">No pending requests yet. Guests can suggest songs from Android or Browser anytime.</p>`; return; }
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
    playB.onclick = () => approvePendingRequestById(req.id, false);
    qB.onclick = () => approvePendingRequestById(req.id, true);
    rejB.onclick = () => rejectPendingRequestById(req.id);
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
  const rttPill = document.getElementById("pSyncRttPill");
  rttPill.classList.toggle("hidden", !p.active);
  if (p.active) {
    rttPill.textContent = p.isHost ? "HOST LOCK" : (p.syncOffsetMs > 0 ? `±${p.syncOffsetMs}ms` : (p.rttMs > 0 ? `${p.rttMs}ms RTT` : "SYNCING"));
  }
  const aaBtn = document.getElementById("pAutoApproveBtn");
  aaBtn.classList.toggle("hidden", !p.active || !p.isHost);
  aaBtn.textContent = p.djOpen ? "⚡ Auto-Accept" : "🛡 Approve";
  aaBtn.classList.toggle("primary", !!p.djOpen);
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
document.getElementById("pAutoApproveBtn").onclick = () => {
  if (!state.party.active || !state.party.isHost) return;
  state.party.djOpen = !state.party.djOpen;
  const msg = state.party.djOpen ? "turned Auto-Approve Suggestions ON ⚡" : "enabled Host Approval Queue 🛡️";
  const cid = "dj_" + Date.now(); state.seenIds.add(cid);
  pushChatFeed({ id: cid, sender: state.party.nick, text: msg, kind: "system", ts: serverNowMs() });
  postToParty({ type: "reaction", room: state.party.code, senderId: peerId, sender: state.party.nick, text: msg, kind: "system", clientId: cid, sentAtMs: serverNowMs() });
  broadcastPartyState(); updatePartyUi();
};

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
document.getElementById("pResyncBtn").onclick = async () => { unlockBrowserMedia(); await pollPartySnapshot(state.party.code, "20m"); sendSyncPing(); if (state.party.lastRemotePacket) await handleRemotePartyState(state.party.lastRemotePacket, true); };

function handleIncomingPartyEvent(outer, silentMode = false) {
  if (!outer || outer.event !== "message" || !outer.message) return null;
  if (outer.time && !state.serverClockOffsetMs) state.serverClockOffsetMs = (outer.time * 1000) - Date.now();
  if (outer.id && state.seenIds.has(outer.id)) return null;
  if (outer.id) state.seenIds.add(outer.id);
  let payload; try { payload = JSON.parse(outer.message); } catch (_) { return null; }
  if (payload.room !== state.party.code) return null;
  if (payload.clientId && state.seenIds.has(payload.clientId)) return null;
  if (payload.clientId) state.seenIds.add(payload.clientId);
  const isMine = payload.senderId === peerId;

  if (payload.type === "sync_ping") {
    if (state.party.isHost && !isMine) {
      const { cur, isPlaying } = getCurrentPlaybackSnapshot();
      const tr = state.queue[state.idx];
      postToParty({
        type: "sync_pong", room: state.party.code, senderId: peerId, to: payload.senderId,
        cid: payload.cid || "", t0: payload.t0 || 0, trackId: tr?.id || "",
        isPlaying, posMs: Math.round((cur || 0) * 1000), epoch: state.party.epoch, seq: ++state.party.seqCounter
      });
    }
    return null;
  }
  if (payload.type === "sync_pong") {
    if (!state.party.isHost && payload.to === peerId) {
      const rtt = payload.t0 ? Math.min(2800, Math.max(10, performance.now() - payload.t0)) : 80;
      const targetSec = ((payload.posMs || 0) + (payload.isPlaying ? rtt / 2 : 0)) / 1000;
      state.party.rttMs = Math.round(rtt);
      const cur = state.queue[state.idx];
      if (cur && (!payload.trackId || cur.id === payload.trackId)) {
        applyWebDriftCorrection(targetSec, !!payload.isPlaying);
      }
      updatePartyUi();
    }
    return null;
  }
  if (payload.type === "rtc" && !isMine) { handleRtcSignal(payload.signal); return null; }
  if (payload.type === "reaction") {
    if (payload.sender) state.party.members.add(payload.sender);
    pushChatFeed({
      id: payload.clientId || outer.id || String(payload.sentAtMs), sender: payload.sender || "Friend",
      text: payload.text || "", kind: payload.kind || "chat", isMine, ts: payload.sentAtMs,
      replyToSender: payload.replySender || "", replyToText: payload.replyText || ""
    });
    if (state.party.isHost && !isMine && (String(payload.text || "").toLowerCase().includes("joined") || String(payload.text || "").toLowerCase().includes("synced"))) broadcastPartyState();
    if (!silentMode) updatePartyUi();
    return null;
  }
  if (payload.type === "request" && state.party.isHost && !isMine && payload.track) {
    const sender = payload.sender || "Guest";
    if (payload.sender) state.party.members.add(sender);
    if (state.party.djOpen) {
      const msg = `⚡ Auto-approved '${payload.track.title || payload.track.t}' (by ${sender})`;
      const cid = "aa_" + Date.now(); state.seenIds.add(cid);
      pushChatFeed({ id: cid, sender: state.party.nick, text: msg, kind: "system", ts: serverNowMs() });
      postToParty({ type: "reaction", room: state.party.code, senderId: peerId, sender: state.party.nick, text: msg, kind: "system", clientId: cid, sentAtMs: serverNowMs() });
      if (payload.queueOnly) enqueueRemotePayloadTrack(payload.track, sender);
      else playRemotePayloadTrack(payload.track, 0, true, false);
    } else {
      const reqId = payload.clientId || outer.id || String(Date.now());
      const normTrack = normalizeRemoteTrack(payload.track);
      enqueuePendingSuggestion({ id: reqId, sender, track: normTrack });
      pushChatFeed({ id: "card_" + reqId, sender, text: `suggested '${normTrack.title}'`, kind: "song_request", songTrack: normTrack, requestId: reqId, ts: payload.sentAtMs || serverNowMs() });
      if (!silentMode) updatePartyUi();
    }
    return null;
  }
  if (payload.type === "state" && !state.party.isHost && !isMine) return payload;
  return null;
}

async function pollPartySnapshot(code, sinceWin = "90s") {
  try {
    const resp = await fetch(`https://ntfy.sh/dotmelo_party_v1_${code}/json?poll=1&since=${sinceWin}`);
    updateServerClockFromResp(resp);
    if (!resp.ok) return false;
    const txt = await resp.text();
    let newestState = null, newestEp = state.party.lastAppliedEpoch || 0, newestSq = state.party.lastAppliedSeq || 0;
    for (const line of txt.split(/\r?\n/)) {
      if (!line.trim()) continue;
      try {
        const stObj = handleIncomingPartyEvent(JSON.parse(line), true);
        if (stObj) {
          const ep = stObj.epoch || 0, sq = stObj.seq || stObj.sentAtMs || 0;
          if ((ep > 0 && ep !== newestEp) || sq > newestSq) { newestEp = ep; newestSq = sq; newestState = stObj; }
        }
      } catch (_) {}
    }
    if (newestState) { await handleRemotePartyState(newestState); return true; }
  } catch (_) {}
  return false;
}

function sendSyncPing() {
  if (!state.party.active || state.party.isHost) return;
  postToParty({ type: "sync_ping", room: state.party.code, senderId: peerId, cid: "wsp_" + Math.random().toString(36).slice(2, 8), t0: performance.now() });
}

function applyWebDriftCorrection(targetSec, shouldPlay) {
  const snap = getCurrentPlaybackSnapshot();
  const baseRate = state.vibes[state.vibeIdx].rate;
  if (shouldPlay !== snap.isPlaying) {
    if (state.activeEngine === "yt" && state.ytPlayer) shouldPlay ? state.ytPlayer.playVideo() : state.ytPlayer.pauseVideo();
    else shouldPlay ? audioEl.play().catch(() => { state.party.autoplayBlocked = true; updateSyncUnlockBanner(); }) : audioEl.pause();
  }
  const diffSec = targetSec - (snap.cur || 0);
  const absMs = Math.round(Math.abs(diffSec) * 1000);
  state.party.syncOffsetMs = absMs;
  if (absMs <= 180) {
    if (state.activeEngine === "audio") audioEl.playbackRate = baseRate;
  } else if (state.activeEngine === "audio" && absMs <= 750 && shouldPlay) {
    audioEl.playbackRate = Math.max(0.85, Math.min(1.25, baseRate * (diffSec > 0 ? 1.045 : 0.955)));
  } else if (absMs > 420) {
    if (state.activeEngine === "audio") audioEl.playbackRate = baseRate;
    seekUnified(targetSec);
  }
}

function connectPartyWs(code) {
  if (state.party.ws) try { state.party.ws.close(); } catch (_) {}
  state.party.wsOpen = false;
  const ws = new WebSocket(`wss://ntfy.sh/dotmelo_party_v1_${code}/ws?since=20s`);
  state.party.ws = ws;
  ws.onopen = () => { state.party.wsOpen = true; if (!state.party.isHost) sendSyncPing(); };
  ws.onmessage = async (ev) => {
    try {
      const stObj = handleIncomingPartyEvent(JSON.parse(ev.data), false);
      if (stObj) await handleRemotePartyState(stObj);
    } catch (_) {}
  };
  ws.onerror = () => { state.party.wsOpen = false; try { ws.close(); } catch (_) {} };
  ws.onclose = () => { state.party.wsOpen = false; if (state.party.active && state.party.code === code) setTimeout(() => { if (state.party.active && state.party.code === code) connectPartyWs(code); }, 3000); };
}

function extractYtId(url = "", id = "") {
  const m = String(url).match(/(?:v=|youtu\.be\/|shorts\/)([A-Za-z0-9_-]{11})/);
  if (m) return m[1];
  if (String(id).startsWith("yt_") && id.length >= 14) return id.slice(3, 14);
  return "";
}
function normalizeRemoteTrack(tr) {
  let vid = extractYtId(tr.yt || tr.y, tr.id);
  const title = tr.title || tr.t || "Party Track";
  const artist = tr.artist || tr.a || "Party Track";
  const rawUrl = tr.url || tr.u || "";
  let directUrl = (!state.isLocalDesktop && rawUrl && !String(rawUrl).includes("googlevideo.com") && !String(rawUrl).includes("saavncdn.com")) ? rawUrl : (state.isLocalDesktop ? rawUrl : "");
  return {
    id: tr.id || (vid ? "yt_" + vid : "party_" + Math.abs(title.split("").reduce((a, b) => ((a << 5) - a + b.charCodeAt(0)) | 0, 0))),
    youtubeId: vid, title, artist, album: tr.album || tr.alb || "Party Sync",
    dur: tr.dur || tr.d || 0, img: tr.img || (vid ? `https://i.ytimg.com/vi/${vid}/sddefault.jpg` : "icon.png"),
    streamUrl: directUrl || "", stag: tr.stag || tr.st || "PARTY SYNC"
  };
}
async function enqueueRemotePayloadTrack(tr, sender) {
  const mapped = normalizeRemoteTrack(tr);
  if (!mapped.youtubeId && !mapped.streamUrl) {
    const hits = await searchUnifiedTracks(`${mapped.title} ${(mapped.artist || "").split(",")[0]}`, 2);
    if (hits.length) { mapped.youtubeId = hits[0].youtubeId || ""; if (!mapped.youtubeId && hits[0].streamUrl) mapped.streamUrl = hits[0].streamUrl; }
  }
  if (!state.queue.some(x => x.id === mapped.id)) state.queue.push(mapped);
  updateLibraryCounts(); renderPartyPlaylist();
  postToParty({ type: "reaction", room: state.party.code, senderId: peerId, sender: state.party.nick, text: `added '${mapped.title}' to playlist (by ${sender})`, kind: "system", sentAtMs: serverNowMs() });
  broadcastPartyState();
}
async function playRemotePayloadTrack(tr, targetPos, shouldPlay, skipBroadcast = true, syncedList = null, syncedIdx = 0) {
  const myToken = ++state.party.syncToken; const resolveStart = performance.now();
  const resolvedTrack = normalizeRemoteTrack(tr);
  if (!resolvedTrack.streamUrl && !resolvedTrack.youtubeId) {
    const hits = await searchUnifiedTracks(`${resolvedTrack.title} ${(resolvedTrack.artist || "").split(",")[0]}`, 3);
    if (hits.length) { resolvedTrack.youtubeId = hits[0].youtubeId || ""; if (!resolvedTrack.youtubeId && hits[0].streamUrl) resolvedTrack.streamUrl = hits[0].streamUrl; }
  }
  if (myToken !== state.party.syncToken) return;
  const resolveElapsedSec = shouldPlay ? Math.min(15, (performance.now() - resolveStart) / 1000) : 0;
  const finalPos = Math.max(0, (targetPos || 0) + resolveElapsedSec);
  let nextQ = Array.isArray(syncedList) && syncedList.length ? syncedList.map(normalizeRemoteTrack) : [resolvedTrack];
  let targetIdx = nextQ.findIndex(x => x.id === resolvedTrack.id || x.title.toLowerCase() === resolvedTrack.title.toLowerCase());
  if (targetIdx >= 0) nextQ[targetIdx] = resolvedTrack; else { nextQ.splice(Math.min(syncedIdx, nextQ.length), 0, resolvedTrack); targetIdx = nextQ.indexOf(resolvedTrack); }
  state.queue = nextQ;
  await playTrackAt(targetIdx, finalPos, shouldPlay, skipBroadcast);
  if (!state.party.isHost) setTimeout(() => sendSyncPing(), 450);
}
async function handleRemotePartyState(payload, forceResync = false) {
  const ep = payload.epoch || 0, sq = payload.seq || payload.sentAtMs || 0;
  if (!forceResync) {
    const chk = shouldAcceptStatePacket(ep, sq);
    if (!chk.ok) return;
    state.party.lastAppliedEpoch = chk.epoch; state.party.lastAppliedSeq = chk.seq;
  }
  state.party.lastRemotePacket = payload;
  if (payload.hostName) { state.party.hostName = payload.hostName; state.party.members.add(payload.hostName); }
  state.party.djOpen = !!payload.djOpen;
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
  const tr = payload.track; if (!tr || !(tr.title || tr.t)) return;
  const compDelta = payload.isPlaying ? Math.min(15000, Math.max(0, serverNowMs() - (payload.sentAtMs || serverNowMs()))) : 0;
  const targetPos = ((payload.posMs || 0) + compDelta) / 1000;
  const cur = state.queue[state.idx];
  const trTitle = tr.title || tr.t || "";
  const same = !forceResync && cur && cur.title.toLowerCase() === trTitle.toLowerCase();
  if (!same) await playRemotePayloadTrack(tr, targetPos, !!payload.isPlaying, true, payload.queue, payload.queueIdx || 0);
  else applyWebDriftCorrection(targetPos, !!payload.isPlaying);
}

async function postToParty(obj) {
  if (!state.party.active) return false;
  try {
    const res = await fetch(`https://ntfy.sh/dotmelo_party_v1_${state.party.code}`, { method: "POST", headers: { "Content-Type": "text/plain; charset=utf-8" }, body: JSON.stringify(obj) });
    updateServerClockFromResp(res);
    return res.ok;
  } catch (_) { return false; }
}
function broadcastPartyState() {
  const p = state.party; if (!p.active || !p.isHost) return;
  const tr = state.queue[state.idx]; const { cur, isPlaying } = getCurrentPlaybackSnapshot();
  const start = state.queue.length <= 9 ? 0 : Math.max(0, Math.min(state.queue.length - 9, state.idx - 1));
  const slice = state.queue.slice(start, start + 9).map(t => encodeCompactTrack(t, true));
  const pkt = {
    type: "state", room: p.code, epoch: p.epoch, senderId: peerId, hostName: p.nick, djOpen: !!p.djOpen,
    liveAudioAllowed: p.liveAudioAllowed, seq: ++p.seqCounter, isPlaying, posMs: Math.round((cur || 0) * 1000), sentAtMs: serverNowMs(),
    queueIdx: Math.max(0, state.idx - start), queue: slice,
    track: tr ? encodeCompactTrack(tr, true) : null
  };
  while (textEncoder.encode(JSON.stringify(pkt)).length > MAX_NTFY_JSON_BYTES && pkt.queue.length > 1) {
    pkt.queue.pop();
    pkt.queueIdx = Math.min(pkt.queueIdx, pkt.queue.length - 1);
  }
  postToParty(pkt);
}

async function joinPartyByCode(rawCode) {
  const code = String(rawCode || "").replace(/\D/g, ""); if (code.length !== 4) return false;
  const nick = document.getElementById("nickInput").value.trim() || userProfile.displayName || (isPhoneUa ? "Mobile" : "Laptop");
  leaveLiveAudioWeb(); clearInterval(state.party.timer); clearInterval(state.party.pollTimer); clearInterval(state.party.syncTimer); state.seenIds.clear();
  state.party = {
    active: true, code, isHost: false, djOpen: false, liveAudioAllowed: false, nick, hostName: "Host",
    ws: null, wsOpen: false, epoch: 0, seqCounter: 0, lastAppliedEpoch: 0, lastAppliedSeq: 0, rttMs: 0, syncOffsetMs: 0,
    timer: null, pollTimer: null, syncTimer: null, activeSubTab: "chat",
    reactions: [], members: new Set([nick]), pendingRequests: [], syncToken: 0, lastRemotePacket: null, autoplayBlocked: false
  };
  document.getElementById("codeInput").value = code; updatePartyUi();
  await pollPartySnapshot(code, "20m"); connectPartyWs(code);
  state.party.pollTimer = setInterval(() => { if (state.party.active) pollPartySnapshot(code, "90s"); }, 2200);
  state.party.syncTimer = setInterval(() => { if (state.party.active && !state.party.isHost && state.idx >= 0) sendSyncPing(); }, 6000);
  const cid = "join_" + peerId + "_" + Date.now(); state.seenIds.add(cid);
  pushChatFeed({ id: cid, sender: nick, text: "joined the party 🎧", kind: "system", ts: serverNowMs() });
  postToParty({ type: "reaction", room: code, senderId: peerId, sender: nick, text: "joined the party 🎧", kind: "system", clientId: cid, sentAtMs: serverNowMs() });
  return true;
}

document.getElementById("hostPartyBtn").onclick = () => {
  unlockBrowserMedia(); leaveLiveAudioWeb(); clearInterval(state.party.timer); clearInterval(state.party.pollTimer); clearInterval(state.party.syncTimer);
  const code = String(Math.floor(1000 + Math.random() * 9000));
  const nick = document.getElementById("nickInput").value.trim() || userProfile.displayName || (isPhoneUa ? "Mobile" : "Laptop");
  state.seenIds.clear();
  state.party = {
    active: true, code, isHost: true, djOpen: false, liveAudioAllowed: false, nick, hostName: nick,
    ws: null, wsOpen: false, epoch: Date.now() + Math.floor(Math.random() * 9999), seqCounter: 0, lastAppliedEpoch: 0, lastAppliedSeq: 0, rttMs: 0, syncOffsetMs: 0,
    timer: null, pollTimer: null, syncTimer: null, activeSubTab: "chat",
    reactions: [], members: new Set([nick]), pendingRequests: [], syncToken: 0, lastRemotePacket: null, autoplayBlocked: false
  };
  connectPartyWs(code); broadcastPartyState();
  state.party.timer = setInterval(() => { if (state.party.active && state.party.isHost) broadcastPartyState(); }, 3200);
  state.party.pollTimer = setInterval(() => { if (state.party.active) pollPartySnapshot(code, "90s"); }, 2200);
  updatePartyUi();
};
document.getElementById("joinPartyBtn").onclick = async () => { unlockBrowserMedia(); const c = document.getElementById("codeInput").value.replace(/\D/g, ""); if (c.length !== 4) return alert("Enter 4-digit Party code"); await joinPartyByCode(c); };
document.getElementById("leavePartyBtn").onclick = () => {
  leaveLiveAudioWeb(); if (state.party.ws) try { state.party.ws.close(); } catch (_) {}
  clearInterval(state.party.timer); clearInterval(state.party.pollTimer); clearInterval(state.party.syncTimer);
  state.party = { active: false, code: "", isHost: false, djOpen: false, liveAudioAllowed: false, nick: state.party.nick, hostName: "", ws: null, wsOpen: false, epoch: 0, seqCounter: 0, lastAppliedEpoch: 0, lastAppliedSeq: 0, rttMs: 0, syncOffsetMs: 0, timer: null, pollTimer: null, syncTimer: null, activeSubTab: "chat", reactions: [], members: new Set(), pendingRequests: [], syncToken: 0, lastRemotePacket: null, autoplayBlocked: false };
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
  const rep = state.replyTo; setReplyTarget(null);
  const now = serverNowMs(), cid = "c_" + peerId + "_" + Date.now(); state.seenIds.add(cid);
  const rSender = rep?.sender || "", rText = (rep?.text || "").slice(0, 90);
  pushChatFeed({ id: cid, sender: state.party.nick, text: msg, kind: "chat", isMine: true, ts: now, replyToSender: rSender, replyToText: rText });
  const ok = await postToParty({
    type: "reaction", room: state.party.code, senderId: peerId, sender: state.party.nick,
    text: msg, kind: "chat", clientId: cid, sentAtMs: now,
    ...(rSender ? { replySender: rSender, replyText: rText } : {})
  });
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

// ==================== HERO DYNAMIC SPIN + WEB CRYPTO AES-256-GCM VAULT ====================
document.getElementById("heroDynamicCard").onclick = () => {
  unlockBrowserMedia();
  if (state.idx >= 0) { navigateTo("player", true); return; }
  if (state.discoverList.length) { state.queue = [...state.discoverList]; playTrackAt(0); navigateTo("player", true); }
};
document.getElementById("heroSpinBtn").onclick = (e) => { e.stopPropagation(); document.getElementById("heroDynamicCard").click(); };

const b64Enc = (buf) => { let bin = ""; new Uint8Array(buf).forEach(b => bin += String.fromCharCode(b)); return btoa(bin); };
const b64Dec = (str) => Uint8Array.from(atob(str), c => c.charCodeAt(0));
async function deriveWebAesKey(pass, saltBytes) {
  const mat = await crypto.subtle.importKey("raw", textEncoder.encode(pass), "PBKDF2", false, ["deriveKey"]);
  return crypto.subtle.deriveKey({ name: "PBKDF2", salt: saltBytes, iterations: 120000, hash: "SHA-256" }, mat, { name: "AES-GCM", length: 256 }, false, ["encrypt", "decrypt"]);
}
async function encryptVaultEnvelope(plainObj, handle, pass) {
  const salt = crypto.getRandomValues(new Uint8Array(16)), iv = crypto.getRandomValues(new Uint8Array(12));
  const key = await deriveWebAesKey(pass, salt);
  const cipherBuf = await crypto.subtle.encrypt({ name: "AES-GCM", iv }, key, textEncoder.encode(JSON.stringify(plainObj)));
  return JSON.stringify({ v: 1, alg: "PBKDF2-SHA256-AES256-GCM", iter: 120000, handle, salt: b64Enc(salt), iv: b64Enc(iv), cipher: b64Enc(cipherBuf), updatedAt: Date.now() });
}
async function decryptVaultEnvelope(envJson, pass) {
  const env = JSON.parse(envJson);
  const key = await deriveWebAesKey(pass, b64Dec(env.salt));
  const plainBuf = await crypto.subtle.decrypt({ name: "AES-GCM", iv: b64Dec(env.iv) }, key, b64Dec(env.cipher));
  return JSON.parse(new TextDecoder().decode(plainBuf));
}
function collectWebSnapshot(handle, displayName) {
  return {
    schema: 1, handle, displayName, avatarColor: userProfile.avatarColor || "#D71921",
    appearanceMode: localStorage.getItem("dotmelo_web_theme") || "dark",
    homeLayout: localStorage.getItem("dotmelo_web_family") || "dotmatrix",
    likedJson: JSON.stringify(state.liked), recentJson: JSON.stringify(state.recent), updatedAt: Date.now()
  };
}
function applyWebSnapshot(snap, fallbackHandle) {
  const h = (snap.handle || fallbackHandle || "user").toLowerCase();
  saveUserProfile({ isGuest: false, handle: h, displayName: snap.displayName || h, avatarColor: snap.avatarColor || "#D71921" });
  try {
    if (snap.likedJson) { const l = JSON.parse(snap.likedJson); if (Array.isArray(l)) { state.liked = l; saveLs(LS_LIKED, l); } }
    if (snap.recentJson) { const r = JSON.parse(snap.recentJson); if (Array.isArray(r)) { state.recent = r; saveLs(LS_RECENT, r); } }
  } catch (_) {}
  updateLibraryCounts(); renderTrackRows("trackList", state.discoverList);
}

const acctModal = document.getElementById("accountModal");
function renderAvatarSwatches() {
  const wrap = document.getElementById("acctAvatarPalette"); wrap.innerHTML = "";
  AVATAR_PALETTE.forEach(hex => {
    const b = document.createElement("button"); b.type = "button"; b.className = "avatar-swatch-btn" + (hex === userProfile.avatarColor ? " active" : "");
    b.style.background = hex; b.textContent = hex === userProfile.avatarColor ? "✓" : "";
    b.onclick = () => { saveUserProfile({ avatarColor: hex }); renderAvatarSwatches(); };
    wrap.appendChild(b);
  });
}
function openAccountModal() {
  document.getElementById("acctModalTitle").textContent = userProfile.isGuest ? `Guest: ${userProfile.displayName}` : `@${userProfile.handle} • AES-256-GCM`;
  document.getElementById("acctGuestNameInp").value = userProfile.displayName || "";
  document.getElementById("acctHandleInp").value = userProfile.handle || "";
  document.getElementById("acctDispInp").value = userProfile.displayName || "";
  document.getElementById("acctGistIdInp").value = userProfile.gistId || "";
  renderAvatarSwatches();
  acctModal.classList.add("open");
}
document.getElementById("accountBtn").onclick = openAccountModal;
document.getElementById("heroAccountCta").onclick = openAccountModal;
document.getElementById("closeAccountBtn").onclick = () => acctModal.classList.remove("open");
acctModal.onclick = (e) => { if (e.target === acctModal) acctModal.classList.remove("open"); };
document.getElementById("acctTabGuest").onclick = () => {
  document.getElementById("acctTabGuest").classList.add("active"); document.getElementById("acctTabLogin").classList.remove("active");
  document.getElementById("acctGuestPanel").classList.remove("hidden"); document.getElementById("acctVaultPanel").classList.add("hidden");
};
document.getElementById("acctTabLogin").onclick = () => {
  document.getElementById("acctTabLogin").classList.add("active"); document.getElementById("acctTabGuest").classList.remove("active");
  document.getElementById("acctVaultPanel").classList.remove("hidden"); document.getElementById("acctGuestPanel").classList.add("hidden");
};
document.getElementById("acctSaveGuestBtn").onclick = () => {
  const n = document.getElementById("acctGuestNameInp").value.trim().slice(0, 24) || "Listener";
  saveUserProfile({ isGuest: true, displayName: n }); state.party.nick = n; acctModal.classList.remove("open");
};
document.getElementById("acctCreateEncBtn").onclick = async () => {
  const h = document.getElementById("acctHandleInp").value.trim().toLowerCase().replace(/[^a-z0-9_.-]/g, "");
  const d = document.getElementById("acctDispInp").value.trim() || h;
  const p = document.getElementById("acctPassInp").value;
  if (h.length < 3 || p.length < 4) return alert("Enter handle (3+ chars) and password (4+ chars)");
  const env = await encryptVaultEnvelope(collectWebSnapshot(h, d), h, p);
  localStorage.setItem(LS_VAULT_PREFIX + h, env);
  saveUserProfile({ isGuest: false, handle: h, displayName: d });
  alert(`Encrypted AES-256-GCM vault created for @${h}!`); acctModal.classList.remove("open");
};
document.getElementById("acctUnlockEncBtn").onclick = async () => {
  const h = document.getElementById("acctHandleInp").value.trim().toLowerCase().replace(/[^a-z0-9_.-]/g, "");
  const p = document.getElementById("acctPassInp").value;
  const raw = localStorage.getItem(LS_VAULT_PREFIX + h);
  if (!raw) return alert(`No local vault found for @${h}. Restore from Gist or paste .dotvault!`);
  try { applyWebSnapshot(await decryptVaultEnvelope(raw, p), h); alert("Vault unlocked!"); acctModal.classList.remove("open"); }
  catch (_) { alert("Wrong password or corrupted vault"); }
};
document.getElementById("acctPushGistBtn").onclick = async () => {
  const h = document.getElementById("acctHandleInp").value.trim().toLowerCase().replace(/[^a-z0-9_.-]/g, "") || "user";
  const d = document.getElementById("acctDispInp").value.trim() || userProfile.displayName;
  const p = document.getElementById("acctPassInp").value, tok = document.getElementById("acctGistTokenInp").value.trim();
  if (p.length < 4 || tok.length < 12) return alert("Enter encryption password + GitHub PAT (gist scope)");
  const env = await encryptVaultEnvelope(collectWebSnapshot(h, d), h, p);
  const gid = document.getElementById("acctGistIdInp").value.trim().split("/").pop() || userProfile.gistId || "";
  const resp = await fetch(gid ? `https://api.github.com/gists/${gid}` : "https://api.github.com/gists", {
    method: gid ? "PATCH" : "POST",
    headers: { Authorization: `Bearer ${tok}`, Accept: "application/vnd.github+json", "Content-Type": "application/json" },
    body: JSON.stringify({ description: "DotMelo Zero-Knowledge Encrypted Vault", public: false, files: { "dotmelo-vault.dotvault": { content: env } } })
  });
  if (!resp.ok) return alert(`Gist upload failed (${resp.status})`);
  const data = await resp.json(); saveUserProfile({ gistId: data.id, isGuest: false, handle: h, displayName: d });
  document.getElementById("acctGistIdInp").value = data.id;
  alert(`Encrypted vault synced to Private Gist: ${data.id}`);
};
document.getElementById("acctPullGistBtn").onclick = async () => {
  const gid = document.getElementById("acctGistIdInp").value.trim().split("/").pop();
  const p = document.getElementById("acctPassInp").value, tok = document.getElementById("acctGistTokenInp").value.trim();
  if (!gid || p.length < 4) return alert("Enter Gist ID and decryption password");
  const hdrs = { Accept: "application/vnd.github+json" }; if (tok) hdrs.Authorization = `Bearer ${tok}`;
  const resp = await fetch(`https://api.github.com/gists/${gid}`, { headers: hdrs });
  if (!resp.ok) return alert(`Could not fetch Gist (${resp.status})`);
  const data = await resp.json(), content = data.files?.["dotmelo-vault.dotvault"]?.content;
  if (!content) return alert("dotmelo-vault.dotvault not found in Gist");
  try {
    const snap = await decryptVaultEnvelope(content, p);
    localStorage.setItem(LS_VAULT_PREFIX + (snap.handle || "user"), content);
    saveUserProfile({ gistId: gid }); applyWebSnapshot(snap, snap.handle);
    alert("Restored & decrypted Gist vault!"); acctModal.classList.remove("open");
  } catch (_) { alert("Decryption failed — check password"); }
};
document.getElementById("acctExportVaultBtn").onclick = async () => {
  const h = document.getElementById("acctHandleInp").value.trim().toLowerCase().replace(/[^a-z0-9_.-]/g, "") || "user";
  const d = document.getElementById("acctDispInp").value.trim() || userProfile.displayName;
  const p = document.getElementById("acctPassInp").value;
  if (p.length < 4) return alert("Enter password (4+ chars) to encrypt .dotvault");
  const env = await encryptVaultEnvelope(collectWebSnapshot(h, d), h, p);
  await navigator.clipboard?.writeText(env).catch(() => {});
  alert("Encrypted .dotvault copied to clipboard! Paste in DotMelo Android app to sync.");
};
document.getElementById("acctImportVaultBtn").onclick = async () => {
  const p = document.getElementById("acctPassInp").value;
  if (p.length < 4) return alert("Enter decryption password first");
  const txt = prompt("Paste encrypted .dotvault JSON from Android:");
  if (!txt) return;
  try {
    const snap = await decryptVaultEnvelope(txt.trim(), p);
    localStorage.setItem(LS_VAULT_PREFIX + (snap.handle || "user"), txt.trim());
    applyWebSnapshot(snap, snap.handle); alert("Decrypted & synced Android vault!"); acctModal.classList.remove("open");
  } catch (_) { alert("Wrong password or invalid .dotvault JSON"); }
};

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
