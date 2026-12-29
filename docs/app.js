(() => {
  'use strict';

  /* =========================================================================
   * DotMelo Unified Web App & Desktop Studio v2.0
   * Real-Time Dual-Broker MQTT Party + Guest Auth + HD Carousel + IG Reels
   * + Dual Video Engine (Direct MP4/HLS + YouTube Error-Recovery) + Settings
   * ========================================================================= */

  const DEFAULT_PROXY = (() => {
    try {
      const origin = window.location && window.location.origin;
      if (origin && /^https?:\/\/(localhost|127\.0\.0\.1)(:\d+)?$/i.test(origin)) {
        return origin;
      }
    } catch (_) {}
    return '';
  })();

  let PROXY = DEFAULT_PROXY;
  const LOCAL_DESKTOP_ORIGIN = 'http://127.0.0.1:48480';
  const REPO_API = 'https://api.github.com/repos/adityasaini404/DotMelo/releases/latest';
  const BROKERS = [
    { name: 'HiveMQ', url: 'wss://broker.hivemq.com:8884/mqtt' },
    { name: 'EMQX', url: 'wss://broker.emqx.io:8084/mqtt' }
  ];
  const AVATAR_COLORS = ['#D71921', '#2563EB', '#10B981', '#8B5CF6', '#F59E0B', '#EC4899'];
  const VIBE_CYCLE = [
    { id: 'normal', label: '1.0x', rate: 1.0 },
    { id: 'crisp', label: '1.08x', rate: 1.08 },
    { id: 'slowed', label: '0.86x Chill', rate: 0.86 },
    { id: 'nightcore', label: '1.22x Night', rate: 1.22 }
  ];

  const LS = {
    GUEST: 'dotmelo_guest_session_v1',
    SETTINGS: 'dotmelo_settings_v1',
    LIKED: 'dotmelo_liked_v1',
    RECENT: 'dotmelo_recent_v1',
    SAVED: 'dotmelo_saved_v1',
    COMMENTS: 'dotmelo_comments_v1',
    CACHE: 'dotmelo_catalog_cache_v1',
    PARTY_CHAT: 'dotmelo_party_chat_v1'
  };

  const $ = (id) => document.getElementById(id);

  function loadJson(key, fallback) {
    try {
      const raw = localStorage.getItem(key);
      return raw ? JSON.parse(raw) : fallback;
    } catch (_) {
      return fallback;
    }
  }
  function saveJson(key, val) {
    try { localStorage.setItem(key, JSON.stringify(val)); } catch (_) {}
  }

  function makeSessionId() {
    const chars = 'abcdef0123456789';
    let out = '';
    for (let i = 0; i < 8; i++) out += chars[Math.floor(Math.random() * chars.length)];
    return out;
  }

  function escapeHtml(s) {
    return String(s || '').replace(/[&<>"']/g, (c) => ({
      '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;'
    }[c]));
  }

  function formatTime(sec) {
    if (!Number.isFinite(sec) || sec < 0) return '0:00';
    const s = Math.floor(sec);
    const m = Math.floor(s / 60);
    const r = s % 60;
    return `${m}:${r < 10 ? '0' : ''}${r}`;
  }

  function hashColor(name) {
    const str = String(name || 'L');
    let h = 0;
    for (let i = 0; i < str.length; i++) h = (h * 31 + str.charCodeAt(i)) | 0;
    return AVATAR_COLORS[Math.abs(h) % AVATAR_COLORS.length];
  }

  function validateGuestName(raw) {
    const cleaned = String(raw || '')
      .replace(/[<>&"'`]/g, '')
      .replace(/\s+/g, ' ')
      .trim()
      .slice(0, 22);
    if (cleaned.length < 2) {
      return { ok: false, error: 'Display name must be at least 2 characters.' };
    }
    if (/^(system|admin|moderator|bot|host\s*bot)$/i.test(cleaned)) {
      return { ok: false, error: 'Please choose a personal display name.' };
    }
    return { ok: true, value: cleaned };
  }

  /* ---------- Toast System ---------- */
  function toast(message, tone = 'info') {
    const stack = $('toastStack');
    if (!stack || !message) return;
    const pill = document.createElement('div');
    pill.className = 'toast-pill';
    if (tone === 'err') pill.style.borderColor = '#ef4444';
    if (tone === 'ok') pill.style.borderColor = '#10b981';
    pill.textContent = String(message);
    stack.appendChild(pill);
    setTimeout(() => {
      pill.style.opacity = '0';
      pill.style.transition = 'opacity 0.25s ease';
      setTimeout(() => pill.remove(), 260);
    }, 3100);
  }

  /* ---------- Persistent Guest & Settings State ---------- */
  const defaultGuest = { sessionId: makeSessionId(), name: 'Listener', color: AVATAR_COLORS[0], customized: false };
  const guest = Object.assign({}, defaultGuest, loadJson(LS.GUEST, {}));
  if (!guest.sessionId) guest.sessionId = makeSessionId();
  saveJson(LS.GUEST, guest);

  const defaultSettings = {
    appearance: 'dark',
    videoQuality: 'auto',
    reelsAutoNext: true,
    reelsMuted: false,
    notifications: true,
    dataSaver: false,
    privateListening: false
  };
  const settings = Object.assign({}, defaultSettings, loadJson(LS.SETTINGS, {}));

  const state = {
    route: 'home',
    routeHistory: [],
    tracks: [],
    queue: [],
    queueIndex: -1,
    activeTrack: null,
    isPlaying: false,
    shuffle: false,
    repeat: false,
    vibeIdx: 0,
    videoMode: false,
    videoMuted: false,
    currentYtId: '',
    usingDirectVideo: false,
    pairedAdaptiveAudio: false,
    videoCandidateList: [],
    videoCandidateIdx: 0,
    ytErrorFallbackTried: false,
    liked: loadJson(LS.LIKED, []),
    recent: loadJson(LS.RECENT, []),
    savedIds: new Set(loadJson(LS.SAVED, [])),
    commentsByTrack: loadJson(LS.COMMENTS, {}),
    lyricsLines: [],
    carouselSlides: [],
    carouselIdx: 0,
    carouselTimer: null,
    carouselPaused: false,
    reelsTracks: [],
    activeReelIdx: -1,
    reelsLoopCurrent: false,
    reelsSpeed: 1.0,
    deferredPrompt: null,
    proxyAvailable: false
  };

  /* ---------- Theme & Settings Studio ---------- */
  const sysDarkQuery = window.matchMedia ? window.matchMedia('(prefers-color-scheme: dark)') : null;

  function applyAppearance(mode) {
    const chosen = mode || settings.appearance || 'dark';
    const resolved = chosen === 'system'
      ? (sysDarkQuery && sysDarkQuery.matches ? 'dark' : 'light')
      : chosen;
    document.documentElement.setAttribute('data-theme', resolved);
    const tb = $('themeBtn');
    if (tb) tb.textContent = resolved === 'light' ? '☾' : '☀';
    const sel = $('setAppearanceSelect');
    if (sel && sel.value !== chosen) sel.value = chosen;
  }

  if (sysDarkQuery && sysDarkQuery.addEventListener) {
    sysDarkQuery.addEventListener('change', () => {
      if (settings.appearance === 'system') applyAppearance('system');
    });
  }

  function renderGuestUi() {
    const letter = (guest.name || 'D').charAt(0).toUpperCase();
    const gDot = $('guestAvatarDot');
    const gLbl = $('guestNameLabel');
    const sSub = $('setGuestNameSub');
    const nInp = $('nickInput');
    const greet = $('heroGreetingBadge');
    if (gDot) {
      gDot.textContent = letter;
      gDot.style.background = guest.color || hashColor(guest.name);
    }
    if (gLbl) gLbl.textContent = guest.name;
    if (sSub) sSub.textContent = `${guest.name} • ID #${guest.sessionId.slice(0, 4)}`;
    if (nInp && !nInp.value.trim()) nInp.value = guest.customized ? guest.name : '';
    if (greet) greet.textContent = `HELLO, ${guest.name.toUpperCase()} • STUDIO`;
  }

  function bindSettingsStudio() {
    applyAppearance(settings.appearance);
    renderGuestUi();

    const sQual = $('setVideoQualSelect');
    const sAuto = $('setReelsAutoNext');
    const sMute = $('setReelsMuted');
    const sNotif = $('setNotifToggle');
    const sSaver = $('setDataSaverToggle');
    const sPriv = $('setPrivateToggle');

    if (sQual) sQual.value = settings.videoQuality;
    if (sAuto) sAuto.checked = !!settings.reelsAutoNext;
    if (sMute) sMute.checked = !!settings.reelsMuted;
    if (sNotif) sNotif.checked = !!settings.notifications;
    if (sSaver) sSaver.checked = !!settings.dataSaver;
    if (sPriv) sPriv.checked = !!settings.privateListening;

    $('setGuestNameRow')?.addEventListener('click', () => {
      openGuestModal({ mode: 'rename', title: 'Update Guest Display Name', confirmLabel: 'Save Name' });
    });

    $('guestProfileBtn')?.addEventListener('click', () => {
      openGuestModal({ mode: 'rename', title: 'Your Guest Identity', confirmLabel: 'Save Name' });
    });

    $('themeBtn')?.addEventListener('click', () => {
      const next = document.documentElement.getAttribute('data-theme') === 'light' ? 'dark' : 'light';
      settings.appearance = next;
      saveJson(LS.SETTINGS, settings);
      applyAppearance(next);
      toast(`Theme set to ${next.toUpperCase()}`, 'ok');
    });

    $('setAppearanceSelect')?.addEventListener('change', (e) => {
      settings.appearance = e.target.value;
      saveJson(LS.SETTINGS, settings);
      applyAppearance(settings.appearance);
      toast(`Appearance: ${settings.appearance}`, 'ok');
    });

    sQual?.addEventListener('change', (e) => {
      settings.videoQuality = e.target.value;
      saveJson(LS.SETTINGS, settings);
      toast(`Default quality: ${settings.videoQuality}`, 'ok');
    });

    sAuto?.addEventListener('change', (e) => {
      settings.reelsAutoNext = !!e.target.checked;
      saveJson(LS.SETTINGS, settings);
      toast(`Reels Auto-Play Next: ${settings.reelsAutoNext ? 'ON' : 'OFF'}`);
    });

    sMute?.addEventListener('change', (e) => {
      settings.reelsMuted = !!e.target.checked;
      saveJson(LS.SETTINGS, settings);
      syncReelsMuteState();
      toast(`Start Reels Muted: ${settings.reelsMuted ? 'ON' : 'OFF'}`);
    });

    sNotif?.addEventListener('change', (e) => {
      settings.notifications = !!e.target.checked;
      saveJson(LS.SETTINGS, settings);
      toast(`Party Alerts: ${settings.notifications ? 'ON' : 'OFF'}`);
    });

    sSaver?.addEventListener('change', (e) => {
      settings.dataSaver = !!e.target.checked;
      saveJson(LS.SETTINGS, settings);
      if (settings.dataSaver && settings.videoQuality === 'auto') {
        settings.videoQuality = '360';
        if (sQual) sQual.value = '360';
        saveJson(LS.SETTINGS, settings);
      }
      toast(`Data-Saving Mode: ${settings.dataSaver ? 'ON (360p preferred)' : 'OFF'}`);
    });

    sPriv?.addEventListener('change', (e) => {
      settings.privateListening = !!e.target.checked;
      saveJson(LS.SETTINGS, settings);
      toast(settings.privateListening ? 'Private Listening enabled (history paused)' : 'Listening history resumed');
    });

    $('setClearCacheRow')?.addEventListener('click', () => {
      localStorage.removeItem(LS.CACHE);
      toast('Cached searches & metadata cleared.', 'ok');
    });

    $('setAboutRow')?.addEventListener('click', () => {
      toast('DotMelo v1.3 • Open-Source GPL-3.0 • MQTT Cross-Device Party');
    });
  }

  /* ---------- Minimal Guest Name / Party Join Modal (Zero Login) ---------- */
  let guestModalCtx = { mode: 'rename', onConfirm: null };

  function openGuestModal(opts = {}) {
    guestModalCtx = opts;
    const modal = $('guestModal');
    if (!modal) return;
    const eyebrow = $('guestModalEyebrow');
    const title = $('guestModalTitle');
    const sub = $('guestModalSub');
    const nameInp = $('guestModalNameInp');
    const codeWrap = $('guestModalCodeWrap');
    const codeInp = $('guestModalCodeInp');
    const errEl = $('guestModalErr');
    const confirmBtn = $('confirmGuestModalBtn');
    const palette = $('guestAvatarPalette');

    if (eyebrow) eyebrow.textContent = opts.mode === 'join' ? 'JOIN LISTENING PARTY' : (opts.mode === 'host' ? 'START LISTENING PARTY' : 'GUEST DISPLAY NAME');
    if (title) title.textContent = opts.title || 'Enter Your Display Name';
    if (sub) sub.textContent = opts.subtitle || 'No login or password required. Your name appears in Party chat & members list.';
    if (nameInp) nameInp.value = guest.customized ? guest.name : '';
    if (codeWrap) codeWrap.classList.toggle('hidden', opts.mode !== 'join');
    if (codeInp) codeInp.value = opts.prefillCode || '';
    if (errEl) { errEl.classList.add('hidden'); errEl.textContent = ''; }
    if (confirmBtn) confirmBtn.textContent = opts.confirmLabel || 'Continue →';

    if (palette) {
      palette.innerHTML = AVATAR_COLORS.map((hex) => `
        <button type="button" data-av-color="${hex}"
          style="width:28px;height:28px;border-radius:50%;background:${hex};border:${guest.color === hex ? '3px solid #fff' : '2px solid transparent'};cursor:pointer;outline:none;">
        </button>
      `).join('');
      palette.querySelectorAll('[data-av-color]').forEach((btn) => {
        btn.addEventListener('click', () => {
          guest.color = btn.getAttribute('data-av-color');
          saveJson(LS.GUEST, guest);
          palette.querySelectorAll('[data-av-color]').forEach((b) => {
            b.style.border = b.getAttribute('data-av-color') === guest.color ? '3px solid #fff' : '2px solid transparent';
          });
        });
      });
    }

    modal.classList.add('open');
    setTimeout(() => nameInp?.focus(), 60);
  }

  function closeGuestModal() {
    $('guestModal')?.classList.remove('open');
  }

  function submitGuestModal() {
    const nameInp = $('guestModalNameInp');
    const codeInp = $('guestModalCodeInp');
    const errEl = $('guestModalErr');
    const res = validateGuestName(nameInp?.value || '');
    if (!res.ok) {
      if (errEl) { errEl.textContent = res.error; errEl.classList.remove('hidden'); }
      return;
    }
    let code = '';
    if (guestModalCtx.mode === 'join') {
      code = String(codeInp?.value || '').replace(/\D/g, '').slice(0, 4);
      if (!/^\d{4}$/.test(code)) {
        if (errEl) { errEl.textContent = 'Enter a valid 4-digit Party Room code.'; errEl.classList.remove('hidden'); }
        return;
      }
    }
    guest.name = res.value;
    guest.customized = true;
    saveJson(LS.GUEST, guest);
    renderGuestUi();
    closeGuestModal();
    if (party.code) {
      party.sendPresence();
      party.renderParticipants();
    }
    if (typeof guestModalCtx.onConfirm === 'function') {
      guestModalCtx.onConfirm(guest.name, code);
    } else {
      toast(`Display name updated to ${guest.name}`, 'ok');
    }
  }

  /* ---------- Navigation & Routing ---------- */
  const VIEW_MAP = {
    home: 'viewHome',
    reels: 'viewReels',
    player: 'viewPlayer',
    party: 'viewParty',
    lyrics: 'viewLyrics',
    library: 'viewLibrary',
    settings: 'viewSettings',
    showcase: 'viewShowcase',
    downloads: 'viewDownloads'
  };

  function navigate(route, pushHistory = true) {
    const target = VIEW_MAP[route] ? route : 'home';
    const prev = state.route;
    if (prev === target) return;

    if (pushHistory && prev) {
      state.routeHistory.push(prev);
      if (state.routeHistory.length > 20) state.routeHistory.shift();
    }

    // Pause Reels if leaving Reels so multiple streams never run simultaneously
    if (prev === 'reels' && target !== 'reels') {
      pauseAllReels();
    }
    if (target === 'reels') {
      pausePrimaryMediaForReels();
      ensureReelsFeed();
    }

    state.route = target;
    document.documentElement.setAttribute('data-route', target);

    Object.entries(VIEW_MAP).forEach(([key, secId]) => {
      const el = $(secId);
      if (el) el.classList.toggle('active', key === target);
    });

    document.querySelectorAll('[data-route]').forEach((el) => {
      if (el.classList.contains('side-nav-btn') || el.classList.contains('mob-tab')) {
        el.classList.toggle('active', el.getAttribute('data-route') === target);
      }
    });

    const routePill = $('topRoutePill');
    if (routePill) routePill.textContent = target.charAt(0).toUpperCase() + target.slice(1);
    $('smartBackBtn')?.classList.toggle('hidden', state.routeHistory.length === 0 && target === 'home');

    if (target === 'library') renderLibrary('liked');
    if (target === 'downloads') loadReleaseAssets();
    if (target === 'lyrics') renderLyrics();
  }

  /* ---------- Dual-Broker MQTT 3.1.1 over WSS Client ---------- */
  function utf8Bytes(str) {
    return new TextEncoder().encode(String(str || ''));
  }
  function encodeVarLen(len) {
    const out = [];
    let x = len;
    do {
      let b = x % 128;
      x = Math.floor(x / 128);
      if (x > 0) b |= 0x80;
      out.push(b);
    } while (x > 0);
    return out;
  }
  function encodeMqttStr(str) {
    const b = utf8Bytes(str);
    return [(b.length >> 8) & 0xff, b.length & 0xff, ...b];
  }
  function concatU8(arrays) {
    const total = arrays.reduce((acc, a) => acc + a.length, 0);
    const out = new Uint8Array(total);
    let offset = 0;
    for (const a of arrays) { out.set(a, offset); offset += a.length; }
    return out;
  }

  function buildMqttConnect(clientId, keepAlive = 35) {
    const vh = [0, 4, 77, 81, 84, 84, 4, 0x02, (keepAlive >> 8) & 0xff, keepAlive & 0xff];
    const pl = encodeMqttStr(clientId);
    const body = new Uint8Array([...vh, ...pl]);
    return new Uint8Array([0x10, ...encodeVarLen(body.length), ...body]);
  }
  function buildMqttSubscribe(packetId, topic, qos = 1) {
    const vh = [(packetId >> 8) & 0xff, packetId & 0xff];
    const pl = [...encodeMqttStr(topic), qos & 0x03];
    const body = new Uint8Array([...vh, ...pl]);
    return new Uint8Array([0x82, ...encodeVarLen(body.length), ...body]);
  }
  function buildMqttPublish(topic, payload, retain = false, qos = 0, packetId = 1) {
    const headerByte = 0x30 | ((qos & 0x03) << 1) | (retain ? 0x01 : 0x00);
    const tBytes = encodeMqttStr(topic);
    const pBytes = utf8Bytes(payload);
    const idBytes = qos > 0 ? [(packetId >> 8) & 0xff, packetId & 0xff] : [];
    const bodyLen = tBytes.length + idBytes.length + pBytes.length;
    const out = new Uint8Array(1 + encodeVarLen(bodyLen).length + bodyLen);
    const varLen = encodeVarLen(bodyLen);
    let pos = 0;
    out[pos++] = headerByte;
    out.set(varLen, pos); pos += varLen.length;
    out.set(tBytes, pos); pos += tBytes.length;
    if (idBytes.length) { out.set(idBytes, pos); pos += idBytes.length; }
    out.set(pBytes, pos);
    return out;
  }
  function buildMqttPuback(packetId) {
    return new Uint8Array([0x40, 2, (packetId >> 8) & 0xff, packetId & 0xff]);
  }

  class MqttBrokerLink {
    constructor(spec, getTopicFilter, onPacketMessage, onStateChange) {
      this.spec = spec;
      this.getTopicFilter = getTopicFilter;
      this.onPacketMessage = onPacketMessage;
      this.onStateChange = onStateChange;
      this.ws = null;
      this.connected = false;
      this.active = false;
      this.rxBuf = new Uint8Array(0);
      this.pktSeq = 1;
      this.backoff = 1400;
      this.retryTimer = null;
      this.pingTimer = null;
      this.clientId = `dmweb_${guest.sessionId}_${Math.floor(1000 + Math.random() * 8999)}`;
    }

    start() {
      this.active = true;
      this.connect();
    }

    stop() {
      this.active = false;
      this.connected = false;
      clearTimeout(this.retryTimer);
      clearInterval(this.pingTimer);
      try {
        if (this.ws && this.ws.readyState === WebSocket.OPEN) {
          this.ws.send(new Uint8Array([0xe0, 0x00]));
        }
        this.ws?.close();
      } catch (_) {}
      this.ws = null;
      this.rxBuf = new Uint8Array(0);
      this.onStateChange();
    }

    connect() {
      if (!this.active) return;
      const filter = this.getTopicFilter();
      if (!filter) return;
      clearTimeout(this.retryTimer);
      try {
        const ws = new WebSocket(this.spec.url, 'mqtt');
        ws.binaryType = 'arraybuffer';
        this.ws = ws;

        ws.onopen = () => {
          this.rxBuf = new Uint8Array(0);
          ws.send(buildMqttConnect(this.clientId, 35));
        };

        ws.onmessage = (ev) => {
          if (!(ev.data instanceof ArrayBuffer)) return;
          this.rxBuf = concatU8([this.rxBuf, new Uint8Array(ev.data)]);
          this.drainPackets();
        };

        ws.onclose = () => {
          this.connected = false;
          clearInterval(this.pingTimer);
          this.onStateChange();
          if (this.active) {
            const wait = this.backoff;
            this.backoff = Math.min(15000, Math.floor(this.backoff * 1.6));
            this.retryTimer = setTimeout(() => this.connect(), wait);
          }
        };

        ws.onerror = () => {
          try { ws.close(); } catch (_) {}
        };
      } catch (_) {
        if (this.active) {
          this.retryTimer = setTimeout(() => this.connect(), this.backoff);
        }
      }
    }

    drainPackets() {
      const dec = new TextDecoder();
      while (this.rxBuf.length >= 2) {
        const h0 = this.rxBuf[0];
        let mult = 1;
        let remLen = 0;
        let idx = 1;
        let done = false;
        while (idx < this.rxBuf.length) {
          const byte = this.rxBuf[idx++];
          remLen += (byte & 0x7f) * mult;
          mult *= 128;
          if ((byte & 0x80) === 0) { done = true; break; }
          if (idx > 5) { this.rxBuf = new Uint8Array(0); return; }
        }
        if (!done || this.rxBuf.length < idx + remLen) break;

        const payloadSlice = this.rxBuf.subarray(idx, idx + remLen);
        this.rxBuf = this.rxBuf.subarray(idx + remLen);
        const type = h0 >> 4;

        if (type === 2) {
          // CONNACK
          if (payloadSlice.length >= 2 && payloadSlice[1] === 0) {
            this.connected = true;
            this.backoff = 1400;
            const filter = this.getTopicFilter();
            if (filter) {
              this.pktSeq = (this.pktSeq % 65000) + 1;
              this.ws.send(buildMqttSubscribe(this.pktSeq, filter, 1));
            }
            clearInterval(this.pingTimer);
            this.pingTimer = setInterval(() => {
              if (this.connected && this.ws?.readyState === WebSocket.OPEN) {
                try { this.ws.send(new Uint8Array([0xc0, 0x00])); } catch (_) {}
              }
            }, 24000);
          }
        } else if (type === 9) {
          // SUBACK — broker subscription active, safe to announce presence & request history
          if (this.connected) this.onStateChange();
        } else if (type === 3) {
          // PUBLISH
          const qos = (h0 >> 1) & 0x03;
          if (payloadSlice.length < 2) continue;
          const tLen = (payloadSlice[0] << 8) | payloadSlice[1];
          let pos = 2;
          if (pos + tLen > payloadSlice.length) continue;
          const topic = dec.decode(payloadSlice.subarray(pos, pos + tLen));
          pos += tLen;
          if (qos > 0) {
            if (pos + 2 > payloadSlice.length) continue;
            const pid = (payloadSlice[pos] << 8) | payloadSlice[pos + 1];
            pos += 2;
            try { this.ws?.send(buildMqttPuback(pid)); } catch (_) {}
          }
          const body = dec.decode(payloadSlice.subarray(pos));
          this.onPacketMessage(topic, body);
        }
      }
    }

    publish(topic, jsonStr, retain = false, qos = 0) {
      if (!this.connected || !this.ws || this.ws.readyState !== WebSocket.OPEN) return false;
      try {
        this.pktSeq = (this.pktSeq % 65000) + 1;
        this.ws.send(buildMqttPublish(topic, jsonStr, retain, qos, this.pktSeq));
        return true;
      } catch (_) {
        return false;
      }
    }
  }

  /* ---------- Cross-Device Real-Time Listening Party Manager ---------- */
  const party = {
    code: '',
    isHost: false,
    hostName: '',
    djOpen: false,
    liveAudioAllowed: false,
    epoch: 0,
    seq: 0,
    msgSeq: 0,
    lastAppliedEpoch: -1,
    lastAppliedSeq: -1,
    replyTarget: null,
    attachedTrack: null,
    pending: [],
    messages: [],
    seenIds: new Set(),
    participants: new Map(),
    brokerLinks: [],
    presenceTimer: null,
    syncSuppressUntil: 0,

    isConnected() {
      return this.brokerLinks.some((b) => b.connected);
    },

    connectedCount() {
      return this.brokerLinks.filter((b) => b.connected).length;
    },

    connectRoom(code, asHost) {
      this.leave(true);
      this.code = code;
      this.isHost = !!asHost;
      if (asHost) this.hostName = guest.name;
      this.epoch = asHost ? Math.floor(Date.now() / 1000) : 0;
      this.seq = 0;
      this.lastAppliedEpoch = -1;
      this.lastAppliedSeq = -1;
      this.seenIds.clear();
      this.participants.clear();
      this.pending = [];
      this.replyTarget = null;

      // Restore cached chat messages for this room
      const cacheMap = loadJson(LS.PARTY_CHAT, {});
      this.messages = Array.isArray(cacheMap[code]) ? cacheMap[code].slice(-40) : [];
      this.messages.forEach((m) => { if (m.id) this.seenIds.add(m.id); });

      this.participants.set(guest.sessionId, {
        sessionId: guest.sessionId,
        name: guest.name,
        color: guest.color,
        isHost: this.isHost,
        lastSeen: Date.now()
      });

      this.brokerLinks = BROKERS.map((spec) => new MqttBrokerLink(
        spec,
        () => (this.code ? `dotmelo/party/v2/${this.code}/#` : ''),
        (topic, body) => this.handleIncoming(topic, body),
        () => {
          this.updateConnectionUi();
          if (this.isConnected() && this.code) {
            this.sendPresence();
            if (this.isHost && state.activeTrack) this.publishState(true);
            else this.publishEvent({ type: 'history_req', senderId: guest.sessionId, sessionId: guest.sessionId, sender: guest.name, sentAtMs: Date.now() }, 0);
          }
        }
      ));
      this.brokerLinks.forEach((b) => b.start());

      clearInterval(this.presenceTimer);
      this.presenceTimer = setInterval(() => {
        if (!this.code) return;
        this.sendPresence();
        const now = Date.now();
        for (const [sid, p] of this.participants.entries()) {
          if (sid !== guest.sessionId && now - p.lastSeen > 75000) {
            this.participants.delete(sid);
          }
        }
        this.renderParticipants();
      }, 22000);

      try {
        const u = new URL(window.location.href);
        u.searchParams.set('party', code);
        window.history.replaceState({}, '', u.toString());
      } catch (_) {}

      this.renderActiveUi();
      this.renderFeed();
      this.renderParticipants();
      this.updateConnectionUi();
      if (this.isHost) {
        if (!state.activeTrack && state.tracks.length) {
          playTrack(state.tracks[0], { queue: state.tracks, index: 0, autoplay: false });
        }
        this.publishState(true);
      }
      navigate('party');
      toast(asHost ? `Party ${code} started as ${guest.name}` : `Connecting to Party ${code}...`, 'ok');
    },

    leave(silent = false) {
      if (this.code && this.isConnected()) {
        this.publishEvent({
          id: `leave_${guest.sessionId}_${Date.now()}`,
          type: 'leave',
          room: this.code,
          senderId: guest.sessionId,
          sessionId: guest.sessionId,
          sender: guest.name,
          sentAtMs: Date.now()
        }, 0);
      }
      clearInterval(this.presenceTimer);
      this.brokerLinks.forEach((b) => b.stop());
      this.brokerLinks = [];
      this.code = '';
      this.isHost = false;
      this.participants.clear();
      this.pending = [];
      this.renderActiveUi();
      this.updateConnectionUi();
      try {
        const u = new URL(window.location.href);
        u.searchParams.delete('party');
        window.history.replaceState({}, '', u.toString());
      } catch (_) {}
      if (!silent) toast('Left Listening Party');
    },

    publishRaw(subtopic, obj, retain = false, qos = 0) {
      if (!this.code) return false;
      const payload = JSON.stringify(Object.assign({ room: this.code, clientId: guest.sessionId, sessionId: guest.sessionId }, obj));
      let anySent = false;
      this.brokerLinks.forEach((b) => {
        if (b.publish(`dotmelo/party/v2/${this.code}/${subtopic}`, payload, retain, qos)) anySent = true;
      });
      return anySent;
    },

    publishEvent(obj, qos = 0) {
      return this.publishRaw('events', obj, false, qos);
    },

    sendPresence() {
      this.participants.set(guest.sessionId, {
        sessionId: guest.sessionId,
        name: guest.name,
        color: guest.color,
        isHost: this.isHost,
        lastSeen: Date.now()
      });
      this.publishEvent({
        id: `pres_${guest.sessionId}_${Date.now()}`,
        type: 'presence',
        senderId: guest.sessionId,
        sessionId: guest.sessionId,
        sender: guest.name,
        color: guest.color,
        isHost: this.isHost,
        sentAtMs: Date.now()
      }, 0);
      this.renderParticipants();
    },

    publishState(force = false) {
      if (!this.code || !this.isHost) return;
      this.seq += 1;
      const posMs = Math.floor((getActiveMediaCurrentTime() || 0) * 1000);
      this.publishRaw('state', {
        type: 'state',
        senderId: guest.sessionId,
        sender: guest.name,
        hostName: this.hostName || guest.name,
        djOpen: this.djOpen,
        liveAudioAllowed: this.liveAudioAllowed,
        isPlaying: state.isPlaying,
        posMs,
        queueIdx: state.queueIndex,
        queue: (state.queue || []).slice(0, 18),
        track: state.activeTrack || null,
        epoch: this.epoch,
        seq: this.seq,
        sentAtMs: Date.now(),
        force: !!force
      }, true, 1);
      this.updateMiniPlayer();
      this.renderQueue();
    },

    sendChat(rawText, attachTrack = null) {
      if (!this.code) return;
      const text = String(rawText || '').trim();
      if (!text && !attachTrack) return;
      const id = `${guest.sessionId}_${Date.now()}_${++this.msgSeq}`;
      const msgObj = {
        id,
        type: 'msg',
        room: this.code,
        senderId: guest.sessionId,
        sessionId: guest.sessionId,
        sender: guest.name,
        text: text || (attachTrack ? `Suggested ${attachTrack.title}` : ''),
        sentAtMs: Date.now(),
        rs: this.replyTarget?.sender || '',
        rt: this.replyTarget?.text || '',
        track: attachTrack || null,
        deliveryState: 'sending'
      };
      this.seenIds.add(id);
      this.appendMessage(msgObj);
      this.replyTarget = null;
      $('pReplyBanner')?.classList.add('hidden');

      const sent = this.publishEvent(Object.assign({}, msgObj, { deliveryState: undefined }), 1);
      msgObj.deliveryState = sent ? 'sent' : 'failed';
      this.renderFeed();

      if (sent) {
        setTimeout(() => {
          const target = this.messages.find((m) => m.id === id);
          if (target && target.deliveryState === 'sending') {
            target.deliveryState = 'sent';
            this.renderFeed();
          }
        }, 6500);
      }
    },

    retryMessage(msgId) {
      const m = this.messages.find((x) => x.id === msgId);
      if (!m || !this.code) return;
      m.deliveryState = 'sending';
      this.renderFeed();
      const sent = this.publishEvent({
        id: m.id,
        type: 'msg',
        senderId: guest.sessionId,
        sessionId: guest.sessionId,
        sender: guest.name,
        text: m.text,
        sentAtMs: m.sentAtMs,
        rs: m.rs || '',
        rt: m.rt || '',
        track: m.track || null
      }, 1);
      m.deliveryState = sent ? 'sent' : 'failed';
      this.renderFeed();
    },

    suggestTrack(track) {
      if (!track) return;
      if (!this.code) {
        toast('Join or start a Party room first.', 'err');
        return;
      }
      if (this.isHost) {
        enqueueAndPlayInParty(track, true);
        toast(`Added "${track.title}" to Party`, 'ok');
        return;
      }
      const reqId = `req_${guest.sessionId}_${Date.now()}`;
      this.publishEvent({
        id: reqId,
        type: 'request',
        senderId: guest.sessionId,
        sessionId: guest.sessionId,
        sender: guest.name,
        track,
        sentAtMs: Date.now()
      }, 1);
      toast(`Suggested "${track.title}" to Host!`, 'ok');
    },

    handleIncoming(topic, rawBody) {
      if (!this.code) return;
      let ev;
      try { ev = JSON.parse(rawBody); } catch (_) { return; }
      if (!ev || typeof ev !== 'object') return;
      // Strict Room Isolation Check
      if (ev.room && String(ev.room) !== String(this.code)) return;

      const sid = String(ev.sessionId || ev.senderId || ev.clientId || '');
      const isSelf = sid === guest.sessionId;

      if (ev.type === 'state' || topic.endsWith('/state')) {
        if (!this.isHost) this.applyRemoteState(ev);
        return;
      }

      if (ev.type === 'presence') {
        if (sid) {
          this.participants.set(sid, {
            sessionId: sid,
            name: ev.sender || 'Listener',
            color: ev.color || hashColor(ev.sender),
            isHost: !!ev.isHost,
            lastSeen: Date.now()
          });
          this.renderParticipants();
        }
        return;
      }

      if (ev.type === 'leave') {
        if (sid && sid !== guest.sessionId) {
          const p = this.participants.get(sid);
          this.participants.delete(sid);
          this.renderParticipants();
          if (p) this.appendSystem(`${p.name} left the party.`);
        }
        return;
      }

      if (ev.type === 'history_req') {
        if (!isSelf && this.messages.length > 0) {
          const slice = this.messages.filter((m) => m.type === 'msg').slice(-40).map((m) => ({
            id: m.id, sender: m.sender, sid: m.sessionId || m.senderId,
            text: m.text, ts: m.sentAtMs, rs: m.rs || '', rt: m.rt || ''
          }));
          if (slice.length) {
            this.publishEvent({
              id: `hs_${guest.sessionId}_${Date.now()}`,
              type: 'history_sync',
              senderId: guest.sessionId,
              sessionId: guest.sessionId,
              sender: guest.name,
              sentAtMs: Date.now(),
              items: slice
            }, 0);
          }
        }
        return;
      }

      if (ev.type === 'history_sync' && Array.isArray(ev.items)) {
        let added = 0;
        for (const item of ev.items) {
          if (!item.id || this.seenIds.has(item.id)) continue;
          this.seenIds.add(item.id);
          this.messages.push({
            id: item.id,
            type: 'msg',
            senderId: item.sid || '',
            sessionId: item.sid || '',
            sender: item.sender || 'Listener',
            text: item.text || '',
            sentAtMs: item.ts || Date.now(),
            rs: item.rs || '',
            rt: item.rt || '',
            deliveryState: 'delivered'
          });
          added++;
        }
        if (added > 0) {
          this.messages.sort((a, b) => (a.sentAtMs || 0) - (b.sentAtMs || 0));
          this.persistChatCache();
          this.renderFeed();
        }
        return;
      }

      if (ev.type === 'msg_ack') {
        if (!isSelf && ev.msgId) {
          const m = this.messages.find((x) => x.id === ev.msgId);
          if (m && m.deliveryState !== 'delivered') {
            m.deliveryState = 'delivered';
            this.renderFeed();
          }
        }
        return;
      }

      if (ev.type === 'clear_chat') {
        this.messages = [];
        this.seenIds.clear();
        this.persistChatCache();
        this.renderFeed();
        this.appendSystem(`${ev.sender || 'Host'} cleared chat.`);
        return;
      }

      if (ev.type === 'msg') {
        if (!ev.id || this.seenIds.has(ev.id)) return;
        this.seenIds.add(ev.id);
        this.appendMessage(Object.assign({}, ev, { deliveryState: isSelf ? 'sent' : 'delivered' }));
        if (!isSelf) {
          if (sid) {
            this.participants.set(sid, {
              sessionId: sid,
              name: ev.sender || 'Listener',
              color: hashColor(ev.sender),
              isHost: !!this.participants.get(sid)?.isHost,
              lastSeen: Date.now()
            });
            this.renderParticipants();
          }
          // Acknowledge cross-device delivery immediately!
          this.publishEvent({
            id: `ack_${ev.id}_${guest.sessionId}`,
            type: 'msg_ack',
            msgId: ev.id,
            senderId: guest.sessionId,
            sessionId: guest.sessionId,
            sender: guest.name,
            sentAtMs: Date.now()
          }, 0);
          if (settings.notifications && state.route !== 'party') {
            toast(`${ev.sender || 'Party'}: ${(ev.text || '').slice(0, 48)}`);
          }
        }
        return;
      }

      if (ev.type === 'reaction' && !isSelf) {
        if (ev.id && this.seenIds.has(ev.id)) return;
        if (ev.id) this.seenIds.add(ev.id);
        this.appendSystem(`${ev.sender || 'Guest'} reacted ${ev.kind || '🔥'}`);
        return;
      }

      if (ev.type === 'request' && ev.track) {
        if (ev.id && this.seenIds.has(ev.id)) return;
        if (ev.id) this.seenIds.add(ev.id);
        if (this.isHost) {
          if (this.djOpen) {
            enqueueAndPlayInParty(ev.track, true);
            this.appendSystem(`Auto-approved "${ev.track.title}" from ${ev.sender || 'Guest'}`);
          } else {
            this.pending.unshift({ id: ev.id, sender: ev.sender || 'Guest', track: ev.track });
            this.renderPending();
            this.showHostAlert(this.pending[0]);
            toast(`Song suggestion from ${ev.sender}: ${ev.track.title}`);
          }
        } else {
          this.appendSystem(`${ev.sender || 'Guest'} suggested "${ev.track.title}"`);
        }
      }
    },

    applyRemoteState(st) {
      const e = Number(st.epoch || 0);
      const s = Number(st.seq || 0);
      if (e < this.lastAppliedEpoch || (e === this.lastAppliedEpoch && s <= this.lastAppliedSeq)) return;
      this.lastAppliedEpoch = e;
      this.lastAppliedSeq = s;
      this.hostName = st.hostName || this.hostName || 'Host';
      this.djOpen = !!st.djOpen;
      this.liveAudioAllowed = !!st.liveAudioAllowed;
      if (Array.isArray(st.queue)) {
        state.queue = st.queue;
        if (typeof st.queueIdx === 'number') state.queueIndex = st.queueIdx;
      }

      const incoming = st.track;
      const elapsedSec = st.isPlaying && st.sentAtMs
        ? Math.max(0, (Date.now() - st.sentAtMs) / 1000)
        : 0;
      const targetSec = Math.max(0, (Number(st.posMs || 0) / 1000) + elapsedSec);

      if (incoming && (!state.activeTrack || state.activeTrack.id !== incoming.id)) {
        playTrack(incoming, {
          queue: state.queue.length ? state.queue : [incoming],
          index: Math.max(0, state.queueIndex),
          autoplay: !!st.isPlaying,
          fromSync: true,
          seekSec: targetSec
        });
      } else {
        this.syncSuppressUntil = Date.now() + 900;
        const cur = getActiveMediaCurrentTime();
        if (Math.abs(cur - targetSec) > 1.8) seekActiveMedia(targetSec);
        if (st.isPlaying !== state.isPlaying) setPlayingState(!!st.isPlaying, true);
      }

      this.updateMiniPlayer();
      this.renderQueue();
      this.renderParticipants();
    },

    appendMessage(msgObj) {
      this.messages.push(msgObj);
      if (this.messages.length > 100) this.messages.shift();
      this.persistChatCache();
      this.renderFeed();
    },

    appendSystem(text) {
      this.messages.push({ id: `sys_${Date.now()}_${Math.random()}`, type: 'sys', text, sentAtMs: Date.now() });
      if (this.messages.length > 100) this.messages.shift();
      this.renderFeed();
    },

    persistChatCache() {
      if (!this.code) return;
      const all = loadJson(LS.PARTY_CHAT, {});
      all[this.code] = this.messages.filter((m) => m.type === 'msg').slice(-40);
      saveJson(LS.PARTY_CHAT, all);
    },

    renderActiveUi() {
      const hasRoom = !!this.code;
      $('partySetup')?.classList.toggle('hidden', hasRoom);
      $('partyActive')?.classList.toggle('hidden', !hasRoom);
      $('suggestHeroBtn')?.classList.toggle('hidden', !hasRoom);
      $('pHostCtrls')?.classList.toggle('hidden', !this.isHost);
      $('pAutoApproveBtn')?.classList.toggle('hidden', !this.isHost);
      if ($('partyCodeDisplay')) $('partyCodeDisplay').textContent = this.code || '0000';
      if ($('pAutoApproveBtn')) {
        $('pAutoApproveBtn').textContent = this.djOpen ? 'Auto-Approve: ON' : 'Auto-Approve: OFF';
      }
      this.updateMiniPlayer();
    },

    updateConnectionUi() {
      const hasRoom = !!this.code;
      const count = this.connectedCount();
      const badge = $('partyStatusBadge');
      const rtt = $('pSyncRttPill');
      if (badge) {
        badge.textContent = !hasRoom ? 'OFFLINE' : (count > 0 ? `LIVE • ${count}x MQTT` : 'RECONNECTING...');
      }
      if (rtt) {
        rtt.classList.toggle('hidden', !hasRoom);
        rtt.textContent = count > 0 ? 'SYNCED' : 'SYNC WAIT';
      }
    },

    renderParticipants() {
      const list = Array.from(this.participants.values());
      const nameCounts = {};
      list.forEach((p) => { nameCounts[p.name] = (nameCounts[p.name] || 0) + 1; });

      const labelOf = (p) => (nameCounts[p.name] > 1 ? `${p.name} #${p.sessionId.slice(0, 4)}` : p.name);
      const count = this.code ? Math.max(1, list.length) : 0;

      if ($('partyMembersText')) {
        $('partyMembersText').textContent = `${count} listening • You: ${guest.name}`;
      }
      const sb = $('sidePartyBadge');
      const mb = $('mobilePartyBadge');
      if (sb) { sb.textContent = String(count); sb.classList.toggle('hidden', !this.code); }
      if (mb) { mb.textContent = String(count); mb.classList.toggle('hidden', !this.code); }

      const strip = $('partyParticipantsStrip');
      if (strip) {
        strip.innerHTML = list.map((p) => {
          const youTag = p.sessionId === guest.sessionId ? ' (You)' : '';
          const hostTag = p.isHost ? ' ★' : '';
          return `<span class="participant-chip ${p.isHost ? 'host' : ''}">${escapeHtml(labelOf(p) + youTag + hostTag)}</span>`;
        }).join('');
      }
    },

    renderFeed() {
      const box = $('partyFeed');
      if (!box) return;
      if (!this.messages.length) {
        box.innerHTML = '<div class="chat-system">Room ready! Send a message from laptop or phone.</div>';
        return;
      }
      box.innerHTML = this.messages.map((m) => {
        if (m.type === 'sys') {
          return `<div class="chat-system">${escapeHtml(m.text)}</div>`;
        }
        const mine = String(m.sessionId || m.senderId || '') === guest.sessionId;
        const sender = m.sender || 'Listener';
        const timeStr = new Date(m.sentAtMs || Date.now()).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' });
        let statusGlyph = '';
        let statusClass = '';
        if (mine) {
          if (m.deliveryState === 'failed') { statusGlyph = ' ⚠ Tap Retry'; statusClass = 'failed'; }
          else if (m.deliveryState === 'delivered') { statusGlyph = ' ✓✓'; statusClass = 'delivered'; }
          else if (m.deliveryState === 'sending') { statusGlyph = ' ⏳'; }
          else { statusGlyph = ' ✓'; }
        }
        const replyHtml = m.rt ? `<div class="chat-reply-quote"><strong>${escapeHtml(m.rs || 'Reply')}</strong>${escapeHtml(m.rt)}</div>` : '';
        const songHtml = m.track ? `
          <div class="chat-song-card" style="margin-top:6px;">
            <strong style="font-size:0.82rem;">♪ ${escapeHtml(m.track.title)}</strong>
            <span style="font-size:0.72rem;color:var(--muted);">${escapeHtml(m.track.artist)}</span>
            <button class="btn primary" data-chat-play-id="${escapeHtml(m.track.id)}" style="padding:4px 10px;font-size:0.72rem;" type="button">▶ Suggest / Play</button>
          </div>` : '';

        return `
          <div class="chat-row ${mine ? 'mine' : ''}">
            ${mine ? '' : `<div class="chat-avatar" style="background:${hashColor(sender)};">${escapeHtml(sender.charAt(0).toUpperCase())}</div>`}
            <div class="chat-bubble ${mine ? 'mine' : ''}" data-msg-id="${escapeHtml(m.id)}" data-sender="${escapeHtml(sender)}" data-text="${escapeHtml(m.text)}">
              ${mine ? '' : `<span class="chat-sender" style="color:${hashColor(sender)};">${escapeHtml(sender)}</span>`}
              ${replyHtml}
              <div>${escapeHtml(m.text)}</div>
              ${songHtml}
              <span class="chat-meta-ts ${statusClass}">${timeStr}${statusGlyph}</span>
            </div>
          </div>`;
      }).join('');
      box.scrollTop = box.scrollHeight;

      box.querySelectorAll('.chat-bubble').forEach((el) => {
        el.addEventListener('click', () => {
          const mid = el.getAttribute('data-msg-id');
          const msgObj = this.messages.find((x) => x.id === mid);
          if (msgObj && msgObj.deliveryState === 'failed') {
            this.retryMessage(mid);
            return;
          }
          this.replyTarget = {
            sender: el.getAttribute('data-sender') || 'Guest',
            text: (el.getAttribute('data-text') || '').slice(0, 72)
          };
          if ($('pReplyText')) $('pReplyText').textContent = `Replying to ${this.replyTarget.sender}: ${this.replyTarget.text}`;
          $('pReplyBanner')?.classList.remove('hidden');
          $('chatInput')?.focus();
        });
      });

      box.querySelectorAll('[data-chat-play-id]').forEach((btn) => {
        btn.addEventListener('click', (e) => {
          e.stopPropagation();
          const tid = btn.getAttribute('data-chat-play-id');
          const found = this.messages.find((m) => m.track && m.track.id === tid)?.track;
          if (found) {
            if (this.isHost || !this.code) playTrack(found);
            else this.suggestTrack(found);
          }
        });
      });
    },

    updateMiniPlayer() {
      const t = state.activeTrack;
      if ($('pPlayerArt')) $('pPlayerArt').src = t?.imageUrl || 'icon.png';
      if ($('pPlayerTitle')) $('pPlayerTitle').textContent = t?.title || 'Room Ready';
      if ($('pPlayerArtist')) $('pPlayerArtist').textContent = t?.artist || 'Waiting for music...';
      if ($('pPlayerStatus')) $('pPlayerStatus').textContent = state.isPlaying ? 'NOW PLAYING' : 'PAUSED';
      if ($('pPlayBtn')) $('pPlayBtn').textContent = state.isPlaying ? '⏸ Pause' : '▶ Play';
    },

    renderQueue() {
      const box = $('partyPlaylistBox');
      if ($('pQueueCount')) $('pQueueCount').textContent = String(state.queue.length);
      if (!box) return;
      if (!state.queue.length) {
        box.innerHTML = '<div class="chat-system">Queue is empty. Search or suggest a track!</div>';
        return;
      }
      box.innerHTML = state.queue.map((t, i) => `
        <div class="pending-item">
          <img src="${escapeHtml(t.imageUrl || 'icon.png')}" width="40" height="40" style="border-radius:8px;object-fit:cover;" alt="" />
          <div class="pending-item-meta">
            <strong>${i === state.queueIndex ? '▶ ' : ''}${escapeHtml(t.title)}</strong>
            <span>${escapeHtml(t.artist)}</span>
          </div>
          ${this.isHost ? `<button class="btn" data-q-play="${i}" type="button">Play</button>` : ''}
        </div>`).join('');
      box.querySelectorAll('[data-q-play]').forEach((b) => {
        b.addEventListener('click', () => {
          const idx = Number(b.getAttribute('data-q-play'));
          if (state.queue[idx]) {
            playTrack(state.queue[idx], { queue: state.queue, index: idx });
            if (this.isHost) this.publishState(true);
          }
        });
      });
    },

    renderPending() {
      const box = $('pendingList');
      if ($('pReqCount')) $('pReqCount').textContent = String(this.pending.length);
      if (!box) return;
      if (!this.pending.length) {
        box.innerHTML = '<div class="chat-system">No pending song suggestions.</div>';
        return;
      }
      box.innerHTML = this.pending.map((item, idx) => `
        <div class="pending-item">
          <img src="${escapeHtml(item.track.imageUrl || 'icon.png')}" width="40" height="40" style="border-radius:8px;object-fit:cover;" alt="" />
          <div class="pending-item-meta">
            <strong>${escapeHtml(item.track.title)}</strong>
            <span>Suggested by ${escapeHtml(item.sender)}</span>
          </div>
          ${this.isHost ? `<button class="btn primary" data-approve-req="${idx}" type="button">Play</button>` : ''}
        </div>`).join('');
      box.querySelectorAll('[data-approve-req]').forEach((b) => {
        b.addEventListener('click', () => {
          const idx = Number(b.getAttribute('data-approve-req'));
          const req = this.pending.splice(idx, 1)[0];
          this.renderPending();
          $('pHostAlertBanner')?.classList.add('hidden');
          if (req?.track) {
            enqueueAndPlayInParty(req.track, true);
            this.appendSystem(`Host played "${req.track.title}" (suggested by ${req.sender})`);
          }
        });
      });
    },

    showHostAlert(req) {
      if (!req || !this.isHost) return;
      const b = $('pHostAlertBanner');
      if ($('pHostAlertText')) $('pHostAlertText').textContent = `🎵 ${req.sender}: ${req.track.title}`;
      b?.classList.remove('hidden');
    }
  };

  function enqueueAndPlayInParty(track, playNow = true) {
    if (!track) return;
    if (!state.queue.some((x) => x.id === track.id)) state.queue.push(track);
    const idx = state.queue.findIndex((x) => x.id === track.id);
    if (playNow) {
      playTrack(track, { queue: state.queue, index: Math.max(0, idx) });
    }
    if (party.isHost) party.publishState(true);
  }

  /* ---------- Multi-Source Live Catalog (iTunes HD + Audius + Local Proxy) ---------- */
  async function checkLocalProxy() {
    const candidates = PROXY ? [PROXY] : [LOCAL_DESKTOP_ORIGIN];
    for (const base of candidates) {
      try {
        const ctl = new AbortController();
        const t = setTimeout(() => ctl.abort(), 1400);
        const r = await fetch(`${base}/api/ping`, { signal: ctl.signal });
        clearTimeout(t);
        if (r.ok) {
          PROXY = base;
          state.proxyAvailable = true;
          return true;
        }
      } catch (_) {}
    }
    state.proxyAvailable = false;
    return false;
  }

  async function fetchItunesSongs(query, limit = 16) {
    const url = `https://itunes.apple.com/search?term=${encodeURIComponent(query)}&media=music&entity=song&limit=${limit}`;
    const r = await fetch(url);
    if (!r.ok) return [];
    const j = await r.json();
    return (j.results || []).filter((x) => x.previewUrl).map((x) => ({
      id: `it_${x.trackId}`,
      title: x.trackName || 'Unknown Track',
      artist: x.artistName || 'Artist',
      album: x.collectionName || '',
      durationSec: Math.round((x.trackTimeMillis || 30000) / 1000),
      imageUrl: String(x.artworkUrl100 || '').replace('100x100bb', '800x800bb'),
      audioUrl: x.previewUrl,
      videoUrl: '',
      ytId: '',
      source: 'ITUNES HD'
    }));
  }

  async function fetchItunesVideos(query, limit = 12) {
    const url = `https://itunes.apple.com/search?term=${encodeURIComponent(query)}&entity=musicVideo&limit=${limit}`;
    const r = await fetch(url);
    if (!r.ok) return [];
    const j = await r.json();
    return (j.results || []).filter((x) => x.previewUrl).map((x) => ({
      id: `itv_${x.trackId}`,
      title: x.trackName || 'Music Video',
      artist: x.artistName || 'Artist',
      album: x.collectionName || 'HD Video',
      durationSec: Math.round((x.trackTimeMillis || 30000) / 1000),
      imageUrl: String(x.artworkUrl100 || '').replace('100x100bb', '1000x1000bb'),
      audioUrl: x.previewUrl,
      videoUrl: x.previewUrl,
      ytId: '',
      source: 'HD VIDEO'
    }));
  }

  async function fetchAudius(query, limit = 10) {
    const url = `https://api.audius.co/v1/tracks/search?query=${encodeURIComponent(query)}&limit=${limit}&app_name=DotMelo`;
    const r = await fetch(url);
    if (!r.ok) return [];
    const j = await r.json();
    return (j.data || []).filter((x) => x.id).map((x) => ({
      id: `aud_${x.id}`,
      title: x.title || 'Indie Track',
      artist: x.user?.name || 'Artist',
      album: 'Audius',
      durationSec: Number(x.duration || 180),
      imageUrl: x.artwork?.['1000x1000'] || x.artwork?.['480x480'] || x.artwork?.['150x150'] || '',
      audioUrl: `https://api.audius.co/v1/tracks/${encodeURIComponent(x.id)}/stream?app_name=DotMelo`,
      videoUrl: '',
      ytId: '',
      source: 'FULL AUDIO'
    }));
  }

  async function fetchProxyCatalog(query) {
    if (!PROXY) return [];
    try {
      const r = await fetch(`${PROXY}/api/search?q=${encodeURIComponent(query)}`);
      if (!r.ok) return [];
      const arr = await r.json();
      const list = Array.isArray(arr) ? arr : (arr.tracks || []);
      return list.map((t) => ({
        id: String(t.id || `px_${t.videoId || Math.random()}`),
        title: t.title || 'Track',
        artist: t.artist || 'Artist',
        album: t.album || '',
        durationSec: Number(t.dur || t.durationSec || 210),
        imageUrl: t.img || t.imageUrl || (t.videoId ? `https://i.ytimg.com/vi/${t.videoId}/hqdefault.jpg` : ''),
        audioUrl: t.streamUrl ? `${PROXY}/api/stream?url=${encodeURIComponent(t.streamUrl)}` : '',
        videoUrl: '',
        ytId: t.videoId || '',
        source: t.stag || 'DOTMELO PROXY'
      }));
    } catch (_) {
      return [];
    }
  }

  async function searchCatalog(query, labelText = '') {
    const cleanQ = String(query || 'Arijit Singh Hindi Hits').trim();
    if ($('listHeading')) $('listHeading').textContent = labelText || `Results: ${cleanQ}`;
    if ($('catalogMeta')) $('catalogMeta').textContent = 'Searching...';
    const listEl = $('trackList');
    if (listEl) listEl.innerHTML = '<div class="skeleton-row"></div><div class="skeleton-row"></div><div class="skeleton-row"></div><div class="skeleton-row"></div>';

    const cacheKey = cleanQ.toLowerCase();
    const cache = loadJson(LS.CACHE, {});
    const cached = cache[cacheKey];
    if (cached && Array.isArray(cached.items) && (Date.now() - cached.ts < 600000)) {
      applyCatalogResults(cached.items, `${cached.items.length} tracks • Cached`);
      return cached.items;
    }

    const [pxRes, vidRes, itRes, audRes] = await Promise.allSettled([
      fetchProxyCatalog(cleanQ),
      fetchItunesVideos(cleanQ, 10),
      fetchItunesSongs(cleanQ, 18),
      fetchAudius(cleanQ, 10)
    ]);

    const merged = [];
    const seenTitleArtist = new Set();
    const pushUnique = (arr) => {
      if (!Array.isArray(arr)) return;
      for (const item of arr) {
        if (!item || !item.title) continue;
        const sig = `${item.title.toLowerCase().slice(0, 22)}|${item.artist.toLowerCase().slice(0, 14)}`;
        if (seenTitleArtist.has(sig)) continue;
        seenTitleArtist.add(sig);
        merged.push(item);
      }
    };

    if (pxRes.status === 'fulfilled') pushUnique(pxRes.value);
    if (vidRes.status === 'fulfilled') pushUnique(vidRes.value);
    if (itRes.status === 'fulfilled') pushUnique(itRes.value);
    if (audRes.status === 'fulfilled') pushUnique(audRes.value);

    cache[cacheKey] = { ts: Date.now(), items: merged };
    saveJson(LS.CACHE, cache);
    applyCatalogResults(merged, `${merged.length} tracks live`);
    return merged;
  }

  function applyCatalogResults(tracks, metaLabel) {
    state.tracks = tracks;
    if ($('catalogMeta')) $('catalogMeta').textContent = metaLabel;
    renderTrackList();
    renderHeroCarousel(tracks);
    if (!state.activeTrack && tracks.length) {
      updateTrackUi(tracks[0]);
    }
  }

  function renderTrackList() {
    const listEl = $('trackList');
    if (!listEl) return;
    if (!state.tracks.length) {
      listEl.innerHTML = '<div class="chat-system">No matching tracks found. Try another search or mood.</div>';
      return;
    }
    listEl.innerHTML = state.tracks.map((t, i) => {
      const isLiked = state.liked.some((x) => x.id === t.id);
      const isActive = state.activeTrack && state.activeTrack.id === t.id;
      const vidTag = t.videoUrl || t.ytId ? ' • HD VIDEO' : '';
      return `
        <div class="track-item ${isActive ? 'active' : ''}" data-track-idx="${i}">
          <img src="${escapeHtml(t.imageUrl || 'icon.png')}" loading="lazy" alt="" />
          <div class="track-meta">
            <strong>${escapeHtml(t.title)}</strong>
            <span>${escapeHtml(t.artist)}${vidTag}</span>
          </div>
          <div class="track-actions">
            ${party.code ? `<button class="suggest-chip-btn" data-suggest-idx="${i}" type="button">+ Party</button>` : ''}
            <button class="mini-icon-btn ${isLiked ? 'liked' : ''}" data-like-idx="${i}" type="button">${isLiked ? '♥' : '♡'}</button>
          </div>
        </div>`;
    }).join('');

    listEl.querySelectorAll('[data-track-idx]').forEach((row) => {
      row.addEventListener('click', (e) => {
        if (e.target.closest('button')) return;
        const idx = Number(row.getAttribute('data-track-idx'));
        playTrack(state.tracks[idx], { queue: state.tracks, index: idx });
        navigate('player');
      });
    });

    listEl.querySelectorAll('[data-like-idx]').forEach((btn) => {
      btn.addEventListener('click', (e) => {
        e.stopPropagation();
        const t = state.tracks[Number(btn.getAttribute('data-like-idx'))];
        if (t) { toggleLike(t); renderTrackList(); }
      });
    });

    listEl.querySelectorAll('[data-suggest-idx]').forEach((btn) => {
      btn.addEventListener('click', (e) => {
        e.stopPropagation();
        const t = state.tracks[Number(btn.getAttribute('data-suggest-idx'))];
        if (t) party.suggestTrack(t);
      });
    });
  }

  /* ---------- Smooth Multi-Slide Hero Carousel ---------- */
  function renderHeroCarousel(tracks) {
    const trackEl = $('heroCarouselTrack');
    const dotsEl = $('carouselDots');
    if (!trackEl || !dotsEl) return;

    const slides = tracks.filter((t) => t.imageUrl).slice(0, 6);
    if (!slides.length) return;
    state.carouselSlides = slides;
    if (state.carouselIdx >= slides.length) state.carouselIdx = 0;

    trackEl.innerHTML = slides.map((t, i) => `
      <div class="carousel-slide" data-slide-idx="${i}">
        <img src="${escapeHtml(t.imageUrl)}" loading="${i === 0 ? 'eager' : 'lazy'}" alt="${escapeHtml(t.title)}" />
        <div class="carousel-scrim"></div>
        <span class="carousel-tag">${t.videoUrl || t.ytId ? 'HD VIDEO • FEATURED' : escapeHtml(t.source || 'FEATURED')}</span>
        <div class="carousel-caption">
          <strong>${escapeHtml(t.title)}</strong>
          <span>${escapeHtml(t.artist)}</span>
        </div>
        <button class="carousel-play-fab" data-slide-play="${i}" type="button" aria-label="Play ${escapeHtml(t.title)}">▶</button>
      </div>`).join('');

    dotsEl.innerHTML = slides.map((_, i) => `
      <button class="carousel-dot ${i === state.carouselIdx ? 'active' : ''}" data-dot-idx="${i}" type="button" aria-label="Slide ${i + 1}"></button>`).join('');

    trackEl.querySelectorAll('[data-slide-idx]').forEach((sl) => {
      sl.addEventListener('click', () => {
        const idx = Number(sl.getAttribute('data-slide-idx'));
        const t = state.carouselSlides[idx];
        if (t) {
          playTrack(t, { queue: state.tracks, index: Math.max(0, state.tracks.indexOf(t)) });
          navigate('player');
        }
      });
    });

    dotsEl.querySelectorAll('[data-dot-idx]').forEach((dot) => {
      dot.addEventListener('click', () => {
        goToCarouselSlide(Number(dot.getAttribute('data-dot-idx')), true);
      });
    });

    goToCarouselSlide(state.carouselIdx, false);
    startCarouselAutoplay();
  }

  function goToCarouselSlide(idx, userInteracted = false) {
    const n = state.carouselSlides.length;
    if (!n) return;
    state.carouselIdx = ((idx % n) + n) % n;
    const trackEl = $('heroCarouselTrack');
    if (trackEl) trackEl.style.transform = `translate3d(-${state.carouselIdx * 100}%, 0, 0)`;
    $('carouselDots')?.querySelectorAll('.carousel-dot').forEach((d, i) => {
      d.classList.toggle('active', i === state.carouselIdx);
    });
    if (userInteracted) startCarouselAutoplay();
  }

  function startCarouselAutoplay() {
    clearInterval(state.carouselTimer);
    state.carouselTimer = setInterval(() => {
      if (state.carouselPaused || document.hidden || state.route !== 'home') return;
      goToCarouselSlide(state.carouselIdx + 1, false);
    }, 5400);
  }

  function bindCarouselControls() {
    const wrap = $('heroCarouselWrap');
    $('carouselPrevBtn')?.addEventListener('click', () => goToCarouselSlide(state.carouselIdx - 1, true));
    $('carouselNextBtn')?.addEventListener('click', () => goToCarouselSlide(state.carouselIdx + 1, true));
    if (!wrap) return;

    wrap.addEventListener('mouseenter', () => { state.carouselPaused = true; });
    wrap.addEventListener('mouseleave', () => { state.carouselPaused = false; });

    let dragStartX = 0;
    let dragging = false;
    wrap.addEventListener('pointerdown', (e) => {
      if (e.target.closest('button')) return;
      dragStartX = e.clientX;
      dragging = true;
      state.carouselPaused = true;
    });
    wrap.addEventListener('pointerup', (e) => {
      if (!dragging) return;
      dragging = false;
      state.carouselPaused = false;
      const dx = e.clientX - dragStartX;
      if (Math.abs(dx) > 40) goToCarouselSlide(dx < 0 ? state.carouselIdx + 1 : state.carouselIdx - 1, true);
    });
    wrap.addEventListener('pointercancel', () => { dragging = false; state.carouselPaused = false; });
  }

  /* ---------- Audio + Video Dual Engine (With Recovery & Lifecycle Cleanup) ---------- */
  const audioEl = $('audioEl');
  let ytPlayer = null;
  let ytReady = false;

  window.onYouTubeIframeAPIReady = () => {
    ytReady = true;
    const mount = $('ytPlayerHost');
    if (mount && !ytPlayer && window.YT?.Player) {
      try {
        ytPlayer = new window.YT.Player('ytPlayerHost', {
          width: '100%',
          height: '100%',
          playerVars: { autoplay: 0, controls: 1, playsinline: 1, rel: 0, modestbranding: 1, origin: window.location.origin },
          events: {
            onStateChange: (ev) => {
              if (ev.data === window.YT.PlayerState.PLAYING) {
                state.isPlaying = true;
                $('videoBufferBadge')?.classList.add('hidden');
                $('videoErrorOverlay')?.classList.add('hidden');
                syncPlayButtonsUi();
              } else if (ev.data === window.YT.PlayerState.PAUSED) {
                state.isPlaying = false;
                syncPlayButtonsUi();
              } else if (ev.data === window.YT.PlayerState.BUFFERING) {
                $('videoBufferBadge')?.classList.remove('hidden');
              } else if (ev.data === window.YT.PlayerState.ENDED) {
                onTrackEnded();
              }
            },
            onError: (ev) => handleYtPlaybackError(ev.data)
          }
        });
      } catch (_) {}
    }
  };

  async function handleYtPlaybackError(errCode) {
    $('videoBufferBadge')?.classList.add('hidden');
    if (!state.activeTrack) return;
    if (!state.ytErrorFallbackTried) {
      state.ytErrorFallbackTried = true;
      toast(`Video embed restricted (${errCode}) — switching to direct HD stream...`);
      const recovered = await tryLoadDirectVideoForTrack(state.activeTrack);
      if (recovered) return;
    }
    const errOverlay = $('videoErrorOverlay');
    const errMsg = $('videoErrorMsg');
    if (errMsg) errMsg.textContent = `This video is embed-restricted on desktop browsers (code ${errCode}). Retry direct stream or continue Audio mode.`;
    errOverlay?.classList.remove('hidden');
  }

  function getActiveMediaCurrentTime() {
    if (state.usingDirectVideo && $('webVideoEl')) return $('webVideoEl').currentTime || 0;
    if (state.videoMode && !state.usingDirectVideo && ytPlayer?.getCurrentTime) return ytPlayer.getCurrentTime() || 0;
    return audioEl?.currentTime || 0;
  }

  function getActiveMediaDuration() {
    if (state.usingDirectVideo && $('webVideoEl') && Number.isFinite($('webVideoEl').duration)) return $('webVideoEl').duration;
    if (state.videoMode && !state.usingDirectVideo && ytPlayer?.getDuration) return ytPlayer.getDuration() || 0;
    if (audioEl && Number.isFinite(audioEl.duration)) return audioEl.duration;
    return state.activeTrack?.durationSec || 0;
  }

  function seekActiveMedia(sec) {
    const t = Math.max(0, Number(sec) || 0);
    if (state.usingDirectVideo && $('webVideoEl')) {
      $('webVideoEl').currentTime = t;
      if (state.pairedAdaptiveAudio && audioEl && audioEl.src) audioEl.currentTime = t;
    } else if (state.videoMode && !state.usingDirectVideo && ytPlayer?.seekTo) ytPlayer.seekTo(t, true);
    else if (audioEl) audioEl.currentTime = t;
  }

  function stopAllVideoElements() {
    const vEl = $('webVideoEl');
    if (vEl) {
      try { vEl.pause(); vEl.removeAttribute('src'); vEl.load(); } catch (_) {}
      vEl.classList.add('hidden');
    }
    try { ytPlayer?.stopVideo?.(); } catch (_) {}
    state.usingDirectVideo = false;
    state.pairedAdaptiveAudio = false;
    $('videoBufferBadge')?.classList.add('hidden');
    $('videoErrorOverlay')?.classList.add('hidden');
  }

  function setPlayingState(shouldPlay, fromSync = false) {
    state.isPlaying = !!shouldPlay;
    if (state.usingDirectVideo && $('webVideoEl')) {
      if (shouldPlay) {
        $('webVideoEl').play().catch(() => showSyncUnlock());
        if (state.pairedAdaptiveAudio && audioEl && audioEl.src) audioEl.play().catch(() => {});
      } else {
        $('webVideoEl').pause();
        if (state.pairedAdaptiveAudio && audioEl) audioEl.pause();
      }
    } else if (state.videoMode && !state.usingDirectVideo && ytPlayer?.playVideo) {
      if (shouldPlay) ytPlayer.playVideo();
      else ytPlayer.pauseVideo();
    } else if (audioEl) {
      if (shouldPlay) audioEl.play().catch(() => showSyncUnlock());
      else audioEl.pause();
    }
    syncPlayButtonsUi();
    if (party.isHost && !fromSync && Date.now() > party.syncSuppressUntil) party.publishState(false);
  }

  function showSyncUnlock() {
    $('syncUnlockBar')?.classList.remove('hidden');
  }

  async function resolveDirectVideoUrl(track) {
    if (!track) return null;
    if (track.videoUrl) return { videoUrl: track.videoUrl, audioUrl: '', isAdaptiveOnly: false };
    if (PROXY) {
      try {
        const qPref = settings.dataSaver ? 360 : (Number(settings.videoQuality) || 720);
        const query = `${track.title || ''} ${track.artist || ''}`.trim();
        const r = await fetch(`${PROXY}/api/video?vid=${encodeURIComponent(track.ytId || '')}&q=${encodeURIComponent(query)}`);
        if (r.ok) {
          const j = await r.json();
          if (j.videoId && !track.ytId) track.ytId = j.videoId;
          const streams = Array.isArray(j.streams) ? j.streams : [];
          const muxedMp4 = streams.filter((s) => s.isMuxed && !s.isHls && s.url);
          const adaptiveMp4 = streams.filter((s) => !s.isMuxed && !s.isHls && s.url);
          const pickBest = (arr) => arr.slice().sort((a, b) => Math.abs((a.height || 480) - qPref) - Math.abs((b.height || 480) - qPref))[0];
          const chosen = pickBest(muxedMp4) || pickBest(adaptiveMp4) || streams[0];
          if (chosen?.url) {
            return {
              videoUrl: `${PROXY}/api/stream?url=${encodeURIComponent(chosen.url)}`,
              audioUrl: (!chosen.isMuxed && j.audioUrl) ? `${PROXY}/api/stream?url=${encodeURIComponent(j.audioUrl)}` : '',
              isAdaptiveOnly: !chosen.isMuxed
            };
          }
        }
      } catch (_) {}
    }
    try {
      const vids = await fetchItunesVideos(`${track.title} ${track.artist}`, 4);
      if (vids.length && vids[0].videoUrl) {
        track.videoUrl = vids[0].videoUrl;
        return { videoUrl: track.videoUrl, audioUrl: '', isAdaptiveOnly: false };
      }
    } catch (_) {}
    return null;
  }

  async function tryLoadDirectVideoForTrack(track) {
    const resolved = await resolveDirectVideoUrl(track);
    if (!resolved?.videoUrl) return false;
    const vEl = $('webVideoEl');
    if (!vEl) return false;

    const resumeSec = audioEl?.currentTime || 0;
    try { audioEl.pause(); } catch (_) {}
    try { ytPlayer?.stopVideo?.(); } catch (_) {}
    $('ytPlayerHost')?.classList.add('hidden');
    vEl.classList.remove('hidden');

    if (resolved.isAdaptiveOnly && audioEl) {
      state.pairedAdaptiveAudio = true;
      vEl.muted = true;
      if (resolved.audioUrl && (!audioEl.src || !track.audioUrl)) {
        audioEl.src = resolved.audioUrl;
      } else if (track.audioUrl && audioEl.src !== track.audioUrl) {
        audioEl.src = track.audioUrl;
      }
      audioEl.muted = state.videoMuted;
      audioEl.playbackRate = VIBE_CYCLE[state.vibeIdx].rate;
      if (resumeSec > 0.5) audioEl.currentTime = resumeSec;
    } else {
      state.pairedAdaptiveAudio = false;
      vEl.muted = state.videoMuted;
    }

    vEl.playbackRate = VIBE_CYCLE[state.vibeIdx].rate;
    $('videoBufferBadge')?.classList.remove('hidden');
    $('videoErrorOverlay')?.classList.add('hidden');

    state.usingDirectVideo = true;
    vEl.src = resolved.videoUrl;
    if (resumeSec > 0.5) vEl.currentTime = resumeSec;
    try {
      await vEl.play();
      if (state.pairedAdaptiveAudio && audioEl && audioEl.src) {
        audioEl.currentTime = vEl.currentTime || 0;
        audioEl.play().catch(() => {});
      }
      $('videoBufferBadge')?.classList.add('hidden');
      state.isPlaying = true;
      syncPlayButtonsUi();
      return true;
    } catch (_) {
      return false;
    }
  }

  async function enterVideoMode(enable) {
    state.videoMode = !!enable;
    $('stageArtBox')?.classList.toggle('hidden', state.videoMode);
    $('videoStage')?.classList.toggle('open', state.videoMode);
    $('videoMuteBtn')?.classList.toggle('hidden', !state.videoMode);
    $('videoFullscreenBtn')?.classList.toggle('hidden', !state.videoMode);
    $('toggleVideoBtn').textContent = state.videoMode ? '🎵 Audio Mode' : '▶ Video Mode';

    if (!state.videoMode) {
      const tPos = getActiveMediaCurrentTime();
      stopAllVideoElements();
      if (state.activeTrack?.audioUrl && audioEl) {
        audioEl.src = state.activeTrack.audioUrl;
        if (tPos > 0) audioEl.currentTime = tPos;
        if (state.isPlaying) audioEl.play().catch(() => {});
      }
      return;
    }

    if (!state.activeTrack) return;
    $('videoBufferBadge')?.classList.remove('hidden');
    state.ytErrorFallbackTried = false;

    const directOk = await tryLoadDirectVideoForTrack(state.activeTrack);
    if (directOk) return;

    if (state.activeTrack.ytId && ytReady && ytPlayer?.loadVideoById) {
      $('ytPlayerHost')?.classList.remove('hidden');
      try { audioEl.pause(); } catch (_) {}
      const startSec = Math.floor(audioEl?.currentTime || 0);
      ytPlayer.loadVideoById({ videoId: state.activeTrack.ytId, startSeconds: startSec });
      return;
    }

    $('videoBufferBadge')?.classList.add('hidden');
    if ($('videoErrorMsg')) $('videoErrorMsg').textContent = 'No direct music video found for this track yet. Tap Retry or keep Audio playback.';
    $('videoErrorOverlay')?.classList.remove('hidden');
  }

  async function playTrack(track, opts = {}) {
    if (!track) return;
    stopAllVideoElements();
    state.activeTrack = track;
    if (Array.isArray(opts.queue) && opts.queue.length) state.queue = opts.queue;
    if (typeof opts.index === 'number') state.queueIndex = opts.index;
    else if (state.queue.length) {
      const f = state.queue.findIndex((x) => x.id === track.id);
      if (f >= 0) state.queueIndex = f;
    }

    updateTrackUi(track);
    recordHistory(track);
    renderTrackList();
    party.updateMiniPlayer();
    party.renderQueue();
    fetchAndRenderLyrics(track);

    const autoplay = opts.autoplay !== false;
    if (state.videoMode) {
      await enterVideoMode(true);
    } else if (track.audioUrl && audioEl) {
      audioEl.src = track.audioUrl;
      audioEl.playbackRate = VIBE_CYCLE[state.vibeIdx].rate;
      if (opts.seekSec > 0) audioEl.currentTime = opts.seekSec;
      if (autoplay) {
        audioEl.play().then(() => {
          state.isPlaying = true;
          syncPlayButtonsUi();
        }).catch(() => {
          state.isPlaying = false;
          syncPlayButtonsUi();
          showSyncUnlock();
        });
      }
    } else if (track.ytId) {
      await enterVideoMode(true);
    }

    if (party.isHost && !opts.fromSync) party.publishState(true);
  }

  function updateTrackUi(t) {
    if (!t) return;
    if ($('heroArt')) $('heroArt').src = t.imageUrl || 'icon.png';
    if ($('heroTitle')) $('heroTitle').textContent = t.title;
    if ($('heroArtist')) $('heroArtist').textContent = t.artist;
    if ($('stageSourceBadge')) $('stageSourceBadge').textContent = t.source || 'DOTMELO HD';
    if ($('dockArt')) $('dockArt').src = t.imageUrl || 'icon.png';
    if ($('dockTitle')) $('dockTitle').textContent = t.title;
    if ($('dockArtist')) $('dockArtist').textContent = t.artist;
    const isLiked = state.liked.some((x) => x.id === t.id);
    if ($('stageLikeBtn')) $('stageLikeBtn').textContent = isLiked ? '♥ Liked' : '♡ Like';
    if ($('totTime')) $('totTime').textContent = formatTime(t.durationSec);
    if ($('mTotTime')) $('mTotTime').textContent = formatTime(t.durationSec);
  }

  function syncPlayButtonsUi() {
    const lbl = state.isPlaying ? '⏸ Pause' : '▶ Play';
    if ($('playBtn')) $('playBtn').textContent = lbl;
    if ($('mPlayBtn')) $('mPlayBtn').textContent = lbl;
    if ($('pPlayBtn')) $('pPlayBtn').textContent = lbl;
    $('vizStrip')?.classList.toggle('playing', state.isPlaying);
  }

  function playNext(manual = false) {
    if (!state.queue.length) state.queue = state.tracks;
    if (!state.queue.length) return;
    if (state.repeat && !manual) {
      seekActiveMedia(0);
      setPlayingState(true);
      return;
    }
    const nextIdx = state.shuffle
      ? Math.floor(Math.random() * state.queue.length)
      : (state.queueIndex + 1) % state.queue.length;
    playTrack(state.queue[nextIdx], { queue: state.queue, index: nextIdx });
  }

  function playPrev() {
    if (getActiveMediaCurrentTime() > 4) { seekActiveMedia(0); return; }
    if (!state.queue.length) state.queue = state.tracks;
    if (!state.queue.length) return;
    const prevIdx = (state.queueIndex - 1 + state.queue.length) % state.queue.length;
    playTrack(state.queue[prevIdx], { queue: state.queue, index: prevIdx });
  }

  function onTrackEnded() {
    state.isPlaying = false;
    syncPlayButtonsUi();
    playNext(false);
  }

  function bindMediaEvents() {
    const vEl = $('webVideoEl');
    if (audioEl) {
      audioEl.volume = 0.95;
      audioEl.addEventListener('timeupdate', onMediaProgress);
      audioEl.addEventListener('ended', onTrackEnded);
      audioEl.addEventListener('playing', () => { state.isPlaying = true; syncPlayButtonsUi(); $('syncUnlockBar')?.classList.add('hidden'); });
      audioEl.addEventListener('pause', () => { state.isPlaying = false; syncPlayButtonsUi(); });
    }
    if (vEl) {
      vEl.addEventListener('timeupdate', onMediaProgress);
      vEl.addEventListener('waiting', () => $('videoBufferBadge')?.classList.remove('hidden'));
      vEl.addEventListener('playing', () => {
        $('videoBufferBadge')?.classList.add('hidden');
        $('videoErrorOverlay')?.classList.add('hidden');
        state.isPlaying = true;
        syncPlayButtonsUi();
      });
      vEl.addEventListener('pause', () => { state.isPlaying = false; syncPlayButtonsUi(); });
      vEl.addEventListener('ended', onTrackEnded);
      vEl.addEventListener('error', () => {
        $('videoBufferBadge')?.classList.add('hidden');
        $('videoErrorOverlay')?.classList.remove('hidden');
      });
    }
    $('retryVideoBtn')?.addEventListener('click', () => {
      if (state.activeTrack) enterVideoMode(true);
    });
    $('syncUnlockBar')?.addEventListener('click', () => {
      $('syncUnlockBar')?.classList.add('hidden');
      setPlayingState(true, true);
    });
  }

  function onMediaProgress() {
    const cur = getActiveMediaCurrentTime();
    const dur = getActiveMediaDuration();
    const pct = dur > 0 ? Math.min(1000, Math.floor((cur / dur) * 1000)) : 0;
    if ($('curTime')) $('curTime').textContent = formatTime(cur);
    if ($('totTime')) $('totTime').textContent = formatTime(dur);
    if ($('mCurTime')) $('mCurTime').textContent = formatTime(cur);
    if ($('mTotTime')) $('mTotTime').textContent = formatTime(dur);
    if ($('pCurTime')) $('pCurTime').textContent = formatTime(cur);
    if ($('pTotTime')) $('pTotTime').textContent = formatTime(dur);
    if ($('seekRange')) $('seekRange').value = String(pct);
    if ($('mSeekRange')) $('mSeekRange').value = String(pct);
    if ($('pSeekRange')) $('pSeekRange').value = String(pct);
    syncLyricHighlight(cur);
  }

  /* ---------- Instagram-Inspired Vertical Video Reels ---------- */
  let reelObserver = null;

  function pausePrimaryMediaForReels() {
    try { audioEl?.pause(); } catch (_) {}
    stopAllVideoElements();
    state.isPlaying = false;
    syncPlayButtonsUi();
  }

  function pauseAllReels() {
    $('reelsFeedContainer')?.querySelectorAll('video, audio').forEach((m) => {
      try { m.pause(); } catch (_) {}
    });
  }

  function syncReelsMuteState() {
    const btn = $('reelsMuteBtn');
    if (btn) btn.textContent = settings.reelsMuted ? '🔇 Muted' : '🔊 Sound';
    $('reelsFeedContainer')?.querySelectorAll('video, audio').forEach((m) => {
      m.muted = !!settings.reelsMuted;
      m.playbackRate = state.reelsSpeed;
    });
  }

  async function ensureReelsFeed() {
    const feed = $('reelsFeedContainer');
    if (!feed) return;
    if (state.reelsTracks.length) return;

    feed.innerHTML = '<div class="skeleton-row" style="height:480px;"></div>';
    let items = [];
    try {
      items = await fetchItunesVideos('Arijit Singh Diljit Bollywood', 12);
    } catch (_) {}
    if (!items.length && state.tracks.length) items = state.tracks.slice(0, 12);
    if (!items.length) items = await searchCatalog('Bollywood Trending', 'Reels Mix');
    state.reelsTracks = items;
    renderReelsFeed();
  }

  function renderReelsFeed() {
    const feed = $('reelsFeedContainer');
    if (!feed) return;
    syncReelsMuteState();

    if (!state.reelsTracks.length) {
      feed.innerHTML = '<div class="chat-system">No Reels available right now. Check connection.</div>';
      return;
    }

    feed.innerHTML = state.reelsTracks.map((t, idx) => {
      const isLiked = state.liked.some((x) => x.id === t.id);
      const isSaved = state.savedIds.has(t.id);
      const cCount = (state.commentsByTrack[t.id] || []).length;
      return `
        <article class="reel-slide" data-reel-idx="${idx}">
          <img class="reel-backdrop-img" src="${escapeHtml(t.imageUrl || 'icon.png')}" alt="" />
          <img class="reel-center-art" src="${escapeHtml(t.imageUrl || 'icon.png')}" alt="${escapeHtml(t.title)}" />
          <video class="hidden" playsinline webkit-playsinline preload="metadata" ${state.reelsLoopCurrent ? 'loop' : ''}></video>
          <audio class="hidden" preload="none"></audio>
          <div class="reel-scrim"></div>
          <div class="reel-spinner-pill hidden">Loading...</div>
          <div class="reel-bottom-meta">
            <strong>${escapeHtml(t.title)}</strong>
            <span>${escapeHtml(t.artist)} • ${escapeHtml(t.source || 'HD REEL')}</span>
          </div>
          <div class="reel-side-rail">
            <div class="reel-rail-item">
              <button class="reel-rail-btn ${isLiked ? 'liked' : ''}" data-reel-like="${idx}" type="button" title="Like">
                <svg viewBox="0 0 24 24" width="22" height="22" fill="currentColor"><path d="M12 21.35l-1.45-1.32C5.4 15.36 2 12.28 2 8.5 2 5.42 4.42 3 7.5 3c1.74 0 3.41.81 4.5 2.09C13.09 3.81 14.76 3 16.5 3 19.58 3 22 5.42 22 8.5c0 3.78-3.4 6.86-8.55 11.54L12 21.35z"/></svg>
              </button>
              <span class="reel-rail-lbl">${isLiked ? 'Liked' : 'Like'}</span>
            </div>
            <div class="reel-rail-item">
              <button class="reel-rail-btn" data-reel-comment="${idx}" type="button" title="Comments">
                <svg viewBox="0 0 24 24" width="22" height="22" fill="currentColor"><path d="M21 6h-2v9H6v2c0 .55.45 1 1 1h11l4 4V7c0-.55-.45-1-1-1zm-4 6V3c0-.55-.45-1-1-1H3c-.55 0-1 .45-1 1v14l4-4h10c.55 0 1-.45 1-1z"/></svg>
              </button>
              <span class="reel-rail-lbl">${cCount}</span>
            </div>
            <div class="reel-rail-item">
              <button class="reel-rail-btn" data-reel-share="${idx}" type="button" title="Share">
                <svg viewBox="0 0 24 24" width="22" height="22" fill="currentColor"><path d="M18 16.08c-.76 0-1.44.3-1.96.77L8.91 12.7c.05-.23.09-.46.09-.7s-.04-.47-.09-.7l7.05-4.11c.54.5 1.25.81 2.04.81 1.66 0 3-1.34 3-3s-1.34-3-3-3-3 1.34-3 3c0 .24.04.47.09.7L8.04 9.81C7.5 9.31 6.79 9 6 9c-1.66 0-3 1.34-3 3s1.34 3 3 3c.79 0 1.5-.31 2.04-.81l7.12 4.16c-.05.21-.08.43-.08.65 0 1.61 1.31 2.92 2.92 2.92s2.92-1.31 2.92-2.92-1.31-2.92-2.92-2.92z"/></svg>
              </button>
              <span class="reel-rail-lbl">Share</span>
            </div>
            <div class="reel-rail-item">
              <button class="reel-rail-btn ${isSaved ? 'liked' : ''}" data-reel-save="${idx}" type="button" title="Save">
                <svg viewBox="0 0 24 24" width="22" height="22" fill="currentColor"><path d="M17 3H7c-1.1 0-1.99.9-1.99 2L5 21l7-3 7 3V5c0-1.1-.9-2-2-2z"/></svg>
              </button>
              <span class="reel-rail-lbl">${isSaved ? 'Saved' : 'Save'}</span>
            </div>
            <div class="reel-rail-item">
              <button class="reel-rail-btn" data-reel-opts="${idx}" type="button" title="More Options">
                <svg viewBox="0 0 24 24" width="22" height="22" fill="currentColor"><path d="M12 8c1.1 0 2-.9 2-2s-.9-2-2-2-2 .9-2 2 .9 2 2 2zm0 2c-1.1 0-2 .9-2 2s.9 2 2 2 2-.9 2-2-.9-2-2-2zm0 6c-1.1 0-2 .9-2 2s.9 2 2 2 2-.9 2-2-.9-2-2-2z"/></svg>
              </button>
              <span class="reel-rail-lbl">More</span>
            </div>
          </div>
        </article>`;
    }).join('');

    bindReelEvents(feed);
  }

  function bindReelEvents(feed) {
    feed.querySelectorAll('.reel-slide').forEach((slide) => {
      slide.addEventListener('click', (e) => {
        if (e.target.closest('.reel-side-rail')) return;
        const vid = slide.querySelector('video');
        const aud = slide.querySelector('audio');
        const target = (!vid.classList.contains('hidden') && vid.src) ? vid : aud;
        if (!target || !target.src) return;
        if (target.paused) target.play().catch(() => {});
        else target.pause();
      });
    });

    feed.querySelectorAll('[data-reel-like]').forEach((btn) => {
      btn.addEventListener('click', () => {
        const idx = Number(btn.getAttribute('data-reel-like'));
        const t = state.reelsTracks[idx];
        if (!t) return;
        const nowLiked = toggleLike(t);
        btn.classList.toggle('liked', nowLiked);
        btn.nextElementSibling.textContent = nowLiked ? 'Liked' : 'Like';
      });
    });

    feed.querySelectorAll('[data-reel-save]').forEach((btn) => {
      btn.addEventListener('click', () => {
        const idx = Number(btn.getAttribute('data-reel-save'));
        const t = state.reelsTracks[idx];
        if (!t) return;
        if (state.savedIds.has(t.id)) state.savedIds.delete(t.id);
        else {
          state.savedIds.add(t.id);
          if (!state.liked.some((x) => x.id === t.id)) toggleLike(t);
        }
        saveJson(LS.SAVED, Array.from(state.savedIds));
        const saved = state.savedIds.has(t.id);
        btn.classList.toggle('liked', saved);
        btn.nextElementSibling.textContent = saved ? 'Saved' : 'Save';
        toast(saved ? `Saved "${t.title}" to Library` : 'Removed from Saved');
      });
    });

    feed.querySelectorAll('[data-reel-share]').forEach((btn) => {
      btn.addEventListener('click', () => {
        const idx = Number(btn.getAttribute('data-reel-share'));
        openShareModal(state.reelsTracks[idx]);
      });
    });

    feed.querySelectorAll('[data-reel-comment]').forEach((btn) => {
      btn.addEventListener('click', () => {
        const idx = Number(btn.getAttribute('data-reel-comment'));
        openReelCommentsModal(state.reelsTracks[idx], btn);
      });
    });

    feed.querySelectorAll('[data-reel-opts]').forEach((btn) => {
      btn.addEventListener('click', () => {
        const idx = Number(btn.getAttribute('data-reel-opts'));
        openReelOptionsModal(idx);
      });
    });

    if (reelObserver) reelObserver.disconnect();
    reelObserver = new IntersectionObserver((entries) => {
      for (const entry of entries) {
        const idx = Number(entry.target.getAttribute('data-reel-idx'));
        if (entry.isIntersecting && entry.intersectionRatio >= 0.65) {
          activateReelSlide(idx);
        }
      }
    }, { root: feed, threshold: [0.65] });

    feed.querySelectorAll('.reel-slide').forEach((s) => reelObserver.observe(s));
  }

  async function activateReelSlide(idx) {
    const feed = $('reelsFeedContainer');
    if (!feed || state.route !== 'reels') return;
    state.activeReelIdx = idx;
    const slides = feed.querySelectorAll('.reel-slide');
    slides.forEach((s, i) => {
      if (i !== idx) {
        try { s.querySelector('video')?.pause(); } catch (_) {}
        try { s.querySelector('audio')?.pause(); } catch (_) {}
      }
    });

    const slide = slides[idx];
    const track = state.reelsTracks[idx];
    if (!slide || !track) return;

    const vid = slide.querySelector('video');
    const aud = slide.querySelector('audio');
    const centerArt = slide.querySelector('.reel-center-art');
    const spin = slide.querySelector('.reel-spinner-pill');

    spin?.classList.remove('hidden');
    let vUrl = track.videoUrl;
    let isAdaptive = false;
    if (!vUrl && track.ytId && PROXY) {
      const resV = await resolveDirectVideoUrl(track);
      if (resV?.videoUrl) {
        vUrl = resV.videoUrl;
        isAdaptive = !!resV.isAdaptiveOnly;
      }
    }

    if (vUrl && vid && !isAdaptive) {
      if (vid.src !== vUrl) vid.src = vUrl;
      vid.muted = !!settings.reelsMuted;
      vid.playbackRate = state.reelsSpeed;
      vid.loop = !!state.reelsLoopCurrent;
      vid.oncanplay = () => {
        spin?.classList.add('hidden');
        vid.classList.remove('hidden');
        centerArt?.classList.add('hidden');
      };
      vid.onended = () => onReelEnded(idx);
      vid.play().catch(() => { spin?.classList.add('hidden'); });
    } else if (track.audioUrl && aud) {
      vid?.classList.add('hidden');
      centerArt?.classList.remove('hidden');
      if (aud.src !== track.audioUrl) aud.src = track.audioUrl;
      aud.muted = !!settings.reelsMuted;
      aud.playbackRate = state.reelsSpeed;
      aud.loop = !!state.reelsLoopCurrent;
      aud.oncanplay = () => spin?.classList.add('hidden');
      aud.onended = () => onReelEnded(idx);
      aud.play().catch(() => spin?.classList.add('hidden'));
    } else {
      spin?.classList.add('hidden');
    }

    // Intelligent Preload of Next Reel
    const nextTrack = state.reelsTracks[idx + 1];
    if (nextTrack && nextTrack.videoUrl && slides[idx + 1]) {
      const nv = slides[idx + 1].querySelector('video');
      if (nv && !nv.src) nv.src = nextTrack.videoUrl;
    }
  }

  function onReelEnded(idx) {
    const feed = $('reelsFeedContainer');
    if (!feed || state.reelsLoopCurrent || !settings.reelsAutoNext) return;
    const slides = feed.querySelectorAll('.reel-slide');
    if (idx + 1 < slides.length) {
      slides[idx + 1].scrollIntoView({ behavior: 'smooth', block: 'start' });
    }
  }

  function openReelOptionsModal(idx) {
    const track = state.reelsTracks[idx];
    const modal = $('reelOptionsModal');
    const col = $('reelOptsList');
    if (!track || !modal || !col) return;

    const btn = (label, onClick) => {
      const b = document.createElement('button');
      b.className = 'btn';
      b.style.justifyContent = 'flex-start';
      b.type = 'button';
      b.textContent = label;
      b.addEventListener('click', () => onClick(b));
      col.appendChild(b);
    };

    col.innerHTML = '';
    btn('📤 Share Reel...', () => { modal.classList.remove('open'); openShareModal(track); });
    btn('🔗 Copy Track Link', () => { copyText(buildShareLink(track)); toast('Link copied!', 'ok'); });
    btn(`🎞 Quality: ${settings.videoQuality.toUpperCase()} (Tap to cycle)`, () => {
      const order = ['auto', '1080', '720', '480', '360'];
      settings.videoQuality = order[(order.indexOf(settings.videoQuality) + 1) % order.length];
      saveJson(LS.SETTINGS, settings);
      if ($('setVideoQualSelect')) $('setVideoQualSelect').value = settings.videoQuality;
      modal.classList.remove('open');
      toast(`Video Quality: ${settings.videoQuality}`);
    });
    btn(`⚡ Playback Speed: ${state.reelsSpeed}x`, () => {
      const sOrder = [1.0, 1.25, 1.5, 0.75];
      state.reelsSpeed = sOrder[(sOrder.indexOf(state.reelsSpeed) + 1) % sOrder.length];
      syncReelsMuteState();
      modal.classList.remove('open');
      toast(`Reel Speed: ${state.reelsSpeed}x`);
    });
    btn(settings.reelsMuted ? '🔊 Unmute Reels' : '🔇 Mute Reels', () => {
      settings.reelsMuted = !settings.reelsMuted;
      saveJson(LS.SETTINGS, settings);
      if ($('setReelsMuted')) $('setReelsMuted').checked = settings.reelsMuted;
      syncReelsMuteState();
      modal.classList.remove('open');
    });
    btn(`⏭ Auto-Play Next: ${settings.reelsAutoNext ? 'ON' : 'OFF'}`, () => {
      settings.reelsAutoNext = !settings.reelsAutoNext;
      saveJson(LS.SETTINGS, settings);
      if ($('setReelsAutoNext')) $('setReelsAutoNext').checked = settings.reelsAutoNext;
      modal.classList.remove('open');
      toast(`Auto-Play Next: ${settings.reelsAutoNext ? 'ON' : 'OFF'}`);
    });
    btn(`🔁 Loop Current Reel: ${state.reelsLoopCurrent ? 'ON' : 'OFF'}`, () => {
      state.reelsLoopCurrent = !state.reelsLoopCurrent;
      renderReelsFeed();
      modal.classList.remove('open');
      toast(`Loop Reel: ${state.reelsLoopCurrent ? 'ON' : 'OFF'}`);
    });
    btn('🎵 Open in Full Player Stage', () => {
      modal.classList.remove('open');
      pauseAllReels();
      playTrack(track, { queue: state.reelsTracks, index: idx });
      navigate('player');
    });
    btn('⚑ Report / Skip Track', () => {
      state.reelsTracks.splice(idx, 1);
      modal.classList.remove('open');
      renderReelsFeed();
      toast('Reel hidden from your session.');
    });

    modal.classList.add('open');
  }

  function openReelCommentsModal(track, badgeBtn) {
    const modal = $('reelOptionsModal');
    const col = $('reelOptsList');
    if (!track || !modal || !col) return;

    const list = state.commentsByTrack[track.id] || [];
    const renderC = () => {
      col.innerHTML = '';
      const header = document.createElement('p');
      header.style.cssText = 'font-size:0.8rem;color:var(--muted);margin-bottom:4px;';
      header.textContent = `Comments on ${track.title} (${list.length})`;
      col.appendChild(header);

      const listDiv = document.createElement('div');
      listDiv.style.cssText = 'max-height:220px;overflow-y:auto;display:flex;flex-direction:column;gap:6px;margin-bottom:8px;';
      listDiv.innerHTML = list.length ? list.map((c) => `
        <div style="padding:7px 10px;border-radius:11px;background:var(--elevated);border:1px solid var(--stroke);font-size:0.82rem;">
          <strong style="color:var(--accent);font-size:0.74rem;">${escapeHtml(c.sender)}</strong>
          <div>${escapeHtml(c.text)}</div>
        </div>`).join('') : '<div class="chat-system">Be the first to comment!</div>';
      col.appendChild(listDiv);

      const row = document.createElement('form');
      row.className = 'party-row';
      row.innerHTML = '<input type="text" placeholder="Add a comment..." maxlength="160" /><button class="btn primary" type="submit">Post</button>';
      row.addEventListener('submit', (e) => {
        e.preventDefault();
        const inp = row.querySelector('input');
        const txt = String(inp?.value || '').trim();
        if (!txt) return;
        list.push({ sender: guest.name, text: txt, ts: Date.now() });
        state.commentsByTrack[track.id] = list;
        saveJson(LS.COMMENTS, state.commentsByTrack);
        if (badgeBtn?.nextElementSibling) badgeBtn.nextElementSibling.textContent = String(list.length);
        if (party.code) party.sendChat(`Comment on "${track.title}": ${txt}`);
        renderC();
      });
      col.appendChild(row);
    };
    renderC();
    modal.classList.add('open');
  }

  /* ---------- Instagram-Style Share Sheet ---------- */
  function buildShareLink(track = null) {
    try {
      const u = new URL(window.location.href);
      if (party.code) u.searchParams.set('party', party.code);
      else u.searchParams.delete('party');
      if (track?.title) u.searchParams.set('q', track.title);
      return u.toString();
    } catch (_) {
      return window.location.href;
    }
  }

  async function copyText(str) {
    try { await navigator.clipboard.writeText(str); } catch (_) {}
  }

  function openShareModal(track = null) {
    const modal = $('shareModal');
    const col = $('shareActionsCol');
    if (!modal || !col) return;
    const targetTrack = track || state.activeTrack;
    const url = buildShareLink(targetTrack);
    const shareMsg = party.code
      ? `Join my DotMelo Listening Party (Room ${party.code})! ${url}`
      : `Listen to "${targetTrack?.title || 'DotMelo'}" on DotMelo: ${url}`;

    if ($('shareModalTitle')) $('shareModalTitle').textContent = targetTrack ? `Share "${targetTrack.title}"` : 'Share DotMelo';
    if ($('shareModalSub')) $('shareModalSub').textContent = party.code ? `Active Party Room ${party.code} • Choose where to share:` : 'Share link cleanly across apps or copy URL:';

    col.innerHTML = '';
    const addShareBtn = (label, primary, handler) => {
      const b = document.createElement('button');
      b.className = primary ? 'btn primary' : 'btn';
      b.style.justifyContent = 'flex-start';
      b.type = 'button';
      b.textContent = label;
      b.addEventListener('click', handler);
      col.appendChild(b);
    };

    if (party.code && targetTrack) {
      addShareBtn(`🎉 Send to Party Room ${party.code}`, true, () => {
        party.suggestTrack(targetTrack);
        modal.classList.remove('open');
      });
    }
    addShareBtn('🔗 Copy Invite / Track Link', !party.code, async () => {
      await copyText(url);
      modal.classList.remove('open');
      toast('Link copied to clipboard!', 'ok');
    });
    addShareBtn('💬 Share to WhatsApp', false, () => {
      window.open(`https://wa.me/?text=${encodeURIComponent(shareMsg)}`, '_blank', 'noopener');
      modal.classList.remove('open');
    });
    addShareBtn('✈ Share to Telegram', false, () => {
      window.open(`https://t.me/share/url?url=${encodeURIComponent(url)}&text=${encodeURIComponent(shareMsg)}`, '_blank', 'noopener');
      modal.classList.remove('open');
    });
    if (navigator.share) {
      addShareBtn('📱 System Native Share Sheet', false, async () => {
        try { await navigator.share({ title: 'DotMelo', text: shareMsg, url }); } catch (_) {}
        modal.classList.remove('open');
      });
    }
    modal.classList.add('open');
  }

  /* ---------- Synced Lyrics (LRCLIB) ---------- */
  async function fetchAndRenderLyrics(track) {
    state.lyricsLines = [];
    if ($('lyricsTrackMeta')) $('lyricsTrackMeta').textContent = `${track.title} — ${track.artist}`;
    const box = $('lyricsBox');
    if (box) box.innerHTML = '<p class="lyric-line active">Fetching synced lyrics...</p>';

    try {
      const q = `${track.title} ${track.artist}`.replace(/\(.*?\)/g, '').trim();
      const r = await fetch(`https://lrclib.net/api/search?q=${encodeURIComponent(q)}`);
      if (!r.ok) throw new Error('HTTP ' + r.status);
      const list = await r.json();
      const best = Array.isArray(list) ? list[0] : null;
      if (best?.syncedLyrics) {
        state.lyricsLines = best.syncedLyrics.split('\n').map((ln) => {
          const m = ln.match(/\[(\d+):(\d+(?:\.\d+)?)\]\s*(.*)/);
          if (!m) return null;
          return { sec: Number(m[1]) * 60 + Number(m[2]), text: m[3].trim() || '♪' };
        }).filter(Boolean);
      } else if (best?.plainLyrics) {
        state.lyricsLines = best.plainLyrics.split('\n').filter(Boolean).map((text, idx) => ({ sec: idx * 4, text }));
      }
    } catch (_) {}
    renderLyrics();
  }

  function renderLyrics() {
    const box = $('lyricsBox');
    if (!box) return;
    if (!state.lyricsLines.length) {
      box.innerHTML = '<p class="lyric-line active">No synced lyrics found for this track yet.</p>';
      return;
    }
    box.innerHTML = state.lyricsLines.map((l, idx) => `
      <p class="lyric-line" data-lyric-idx="${idx}" data-lyric-sec="${l.sec}">${escapeHtml(l.text)}</p>`).join('');
    box.querySelectorAll('[data-lyric-sec]').forEach((el) => {
      el.addEventListener('click', () => seekActiveMedia(Number(el.getAttribute('data-lyric-sec'))));
    });
  }

  function syncLyricHighlight(sec) {
    if (!state.lyricsLines.length || state.route !== 'lyrics') return;
    let activeIdx = 0;
    for (let i = 0; i < state.lyricsLines.length; i++) {
      if (state.lyricsLines[i].sec <= sec + 0.35) activeIdx = i;
      else break;
    }
    const box = $('lyricsBox');
    box?.querySelectorAll('.lyric-line').forEach((el, i) => {
      const isNow = i === activeIdx;
      el.classList.toggle('active', isNow);
      if (isNow) el.scrollIntoView({ behavior: 'smooth', block: 'center' });
    });
  }

  /* ---------- Library & History ---------- */
  function toggleLike(track) {
    const idx = state.liked.findIndex((x) => x.id === track.id);
    if (idx >= 0) state.liked.splice(idx, 1);
    else state.liked.unshift(track);
    saveJson(LS.LIKED, state.liked);
    if (state.activeTrack?.id === track.id && $('stageLikeBtn')) {
      $('stageLikeBtn').textContent = idx < 0 ? '♥ Liked' : '♡ Like';
    }
    if ($('likedCount')) $('likedCount').textContent = String(state.liked.length);
    return idx < 0;
  }

  function recordHistory(track) {
    if (settings.privateListening) return;
    state.recent = [track, ...state.recent.filter((x) => x.id !== track.id)].slice(0, 40);
    saveJson(LS.RECENT, state.recent);
  }

  function renderLibrary(tab = 'liked') {
    if ($('likedCount')) $('likedCount').textContent = String(state.liked.length);
    if ($('queueCount')) $('queueCount').textContent = String(state.queue.length);
    document.querySelectorAll('[data-libtab]').forEach((b) => {
      b.classList.toggle('active', b.getAttribute('data-libtab') === tab);
    });
    const arr = tab === 'liked' ? state.liked : (tab === 'recent' ? state.recent : state.queue);
    const box = $('libraryList');
    if (!box) return;
    if (!arr.length) {
      box.innerHTML = `<div class="chat-system">No tracks in ${escapeHtml(tab)} yet.</div>`;
      return;
    }
    box.innerHTML = arr.map((t, i) => `
      <div class="track-item" data-lib-idx="${i}">
        <img src="${escapeHtml(t.imageUrl || 'icon.png')}" loading="lazy" alt="" />
        <div class="track-meta">
          <strong>${escapeHtml(t.title)}</strong>
          <span>${escapeHtml(t.artist)}</span>
        </div>
        <button class="btn" type="button">▶ Play</button>
      </div>`).join('');
    box.querySelectorAll('[data-lib-idx]').forEach((row) => {
      row.addEventListener('click', () => {
        const t = arr[Number(row.getAttribute('data-lib-idx'))];
        if (t) { playTrack(t, { queue: arr, index: arr.indexOf(t) }); navigate('player'); }
      });
    });
  }

  /* ---------- GitHub Releases & PWA Installer ---------- */
  async function loadReleaseAssets() {
    try {
      const r = await fetch(REPO_API);
      if (!r.ok) return;
      const rel = await r.json();
      if ($('releaseVersionPill') && rel.tag_name) $('releaseVersionPill').textContent = `Release: ${rel.tag_name}`;
      const assets = Array.isArray(rel.assets) ? rel.assets : [];
      document.querySelectorAll('[data-abi]').forEach((card) => {
        const abi = card.getAttribute('data-abi');
        const match = assets.find((a) => String(a.name || '').toLowerCase().includes(abi));
        if (match?.browser_download_url) {
          card.href = match.browser_download_url;
          const sz = card.querySelector('[data-abi-size]');
          if (sz && match.size) sz.textContent = `${(match.size / 1048576).toFixed(1)} MB ⬇`;
        }
      });
    } catch (_) {}
  }

  function registerPwaAndHooks() {
    if ('serviceWorker' in navigator && window.location.protocol.startsWith('http')) {
      navigator.serviceWorker.register('sw.js').catch(() => {});
    }
    window.addEventListener('beforeinstallprompt', (e) => {
      e.preventDefault();
      state.deferredPrompt = e;
    });
    const triggerInstall = async () => {
      if (state.deferredPrompt) {
        state.deferredPrompt.prompt();
        await state.deferredPrompt.userChoice;
        state.deferredPrompt = null;
      } else {
        toast('Use your browser menu ("Install app" or "Add to Home Screen") to pin DotMelo.');
      }
    };
    $('installPwaBtn')?.addEventListener('click', triggerInstall);
    $('sideInstallBtn')?.addEventListener('click', triggerInstall);
    $('dlInstallPwaCard')?.addEventListener('click', triggerInstall);
  }

  /* ---------- Event Wiring & Initialization ---------- */
  function bindAllControls() {
    // Route Links
    document.querySelectorAll('[data-route]').forEach((el) => {
      el.addEventListener('click', (e) => {
        if (el.tagName === 'A') e.preventDefault();
        navigate(el.getAttribute('data-route'));
      });
    });

    $('smartBackBtn')?.addEventListener('click', () => {
      const prev = state.routeHistory.pop() || 'home';
      navigate(prev, false);
    });

    $('dockTrackTrigger')?.addEventListener('click', () => navigate('player'));

    // Home Search & Moods
    $('searchBtn')?.addEventListener('click', () => searchCatalog($('searchInput')?.value || 'Hindi Hits'));
    $('searchInput')?.addEventListener('keydown', (e) => {
      if (e.key === 'Enter') searchCatalog($('searchInput').value);
    });
    $('moodChips')?.querySelectorAll('.chip').forEach((chip) => {
      chip.addEventListener('click', () => {
        $('moodChips').querySelectorAll('.chip').forEach((c) => c.classList.remove('active'));
        chip.classList.add('active');
        searchCatalog(chip.getAttribute('data-q'), chip.textContent);
      });
    });
    $('shuffleAllBtn')?.addEventListener('click', () => {
      if (!state.tracks.length) return;
      state.shuffle = true;
      playTrack(state.tracks[Math.floor(Math.random() * state.tracks.length)], { queue: state.tracks });
      navigate('player');
    });
    $('autoRadioBtn')?.addEventListener('click', () => {
      state.repeat = false;
      $('autoRadioBtn')?.classList.toggle('active-toggle');
      toast('Continuous Auto-Radio toggled');
    });

    // Player Controls & Seek
    const togglePlay = () => setPlayingState(!state.isPlaying);
    $('playBtn')?.addEventListener('click', togglePlay);
    $('mPlayBtn')?.addEventListener('click', togglePlay);
    $('pPlayBtn')?.addEventListener('click', togglePlay);
    $('prevBtn')?.addEventListener('click', playPrev);
    $('mPrevBtn')?.addEventListener('click', playPrev);
    $('pPrevBtn')?.addEventListener('click', playPrev);
    $('nextBtn')?.addEventListener('click', () => playNext(true));
    $('mNextBtn')?.addEventListener('click', () => playNext(true));
    $('pNextBtn')?.addEventListener('click', () => playNext(true));

    const toggleShuf = () => { state.shuffle = !state.shuffle; toast(`Shuffle: ${state.shuffle ? 'ON' : 'OFF'}`); };
    const toggleRep = () => {
      state.repeat = !state.repeat;
      if ($('mRepeatBtn')) $('mRepeatBtn').textContent = state.repeat ? '🔂 One' : '🔁 Off';
      toast(`Repeat: ${state.repeat ? 'One' : 'Off'}`);
    };
    const cycleVibe = () => {
      state.vibeIdx = (state.vibeIdx + 1) % VIBE_CYCLE.length;
      const v = VIBE_CYCLE[state.vibeIdx];
      if (audioEl) audioEl.playbackRate = v.rate;
      if ($('webVideoEl')) $('webVideoEl').playbackRate = v.rate;
      if ($('speedBtn')) $('speedBtn').textContent = v.label;
      if ($('mVibeBtn')) $('mVibeBtn').textContent = v.label;
    };

    $('shuffleBtn')?.addEventListener('click', toggleShuf);
    $('mShuffleBtn')?.addEventListener('click', toggleShuf);
    $('pShuffleBtn')?.addEventListener('click', toggleShuf);
    $('repeatBtn')?.addEventListener('click', toggleRep);
    $('mRepeatBtn')?.addEventListener('click', toggleRep);
    $('speedBtn')?.addEventListener('click', cycleVibe);
    $('mVibeBtn')?.addEventListener('click', cycleVibe);

    ['seekRange', 'mSeekRange', 'pSeekRange'].forEach((id) => {
      $(id)?.addEventListener('input', (e) => {
        const dur = getActiveMediaDuration();
        if (dur > 0) seekActiveMedia((Number(e.target.value) / 1000) * dur);
      });
    });

    $('volRange')?.addEventListener('input', (e) => {
      const vol = Number(e.target.value);
      if (audioEl) audioEl.volume = vol;
      if ($('webVideoEl')) $('webVideoEl').volume = vol;
    });

    $('toggleVideoBtn')?.addEventListener('click', () => enterVideoMode(!state.videoMode));
    $('videoMuteBtn')?.addEventListener('click', () => {
      state.videoMuted = !state.videoMuted;
      if (state.pairedAdaptiveAudio && audioEl) audioEl.muted = state.videoMuted;
      else if ($('webVideoEl')) $('webVideoEl').muted = state.videoMuted;
      if ($('videoMuteBtn')) $('videoMuteBtn').textContent = state.videoMuted ? '🔇 Unmute' : '🔊 Mute';
    });
    $('videoFullscreenBtn')?.addEventListener('click', () => {
      const stg = $('videoStage');
      if (stg?.requestFullscreen) stg.requestFullscreen().catch(() => {});
    });
    $('stageLikeBtn')?.addEventListener('click', () => {
      if (state.activeTrack) toggleLike(state.activeTrack);
    });
    $('suggestHeroBtn')?.addEventListener('click', () => {
      if (state.activeTrack) party.suggestTrack(state.activeTrack);
    });

    // Visualizer Strip Bars
    const viz = $('vizStrip');
    if (viz) {
      viz.innerHTML = Array.from({ length: 18 }, (_, i) => `<span class="viz-bar" style="height:${6 + (i % 5) * 3}px;animation-delay:${(i * 0.06).toFixed(2)}s;"></span>`).join('');
    }

    // Reels Header & Option Modals
    $('reelsMuteBtn')?.addEventListener('click', () => {
      settings.reelsMuted = !settings.reelsMuted;
      saveJson(LS.SETTINGS, settings);
      if ($('setReelsMuted')) $('setReelsMuted').checked = settings.reelsMuted;
      syncReelsMuteState();
    });
    $('closeReelOptsBtn')?.addEventListener('click', () => $('reelOptionsModal')?.classList.remove('open'));
    $('closeShareBtn')?.addEventListener('click', () => $('shareModal')?.classList.remove('open'));
    $('shareBtn')?.addEventListener('click', () => openShareModal(state.activeTrack));

    // Guest Modal Controls
    $('closeGuestModalBtn')?.addEventListener('click', closeGuestModal);
    $('cancelGuestModalBtn')?.addEventListener('click', closeGuestModal);
    $('confirmGuestModalBtn')?.addEventListener('click', submitGuestModal);
    $('guestModalNameInp')?.addEventListener('keydown', (e) => { if (e.key === 'Enter') submitGuestModal(); });
    $('guestModalCodeInp')?.addEventListener('keydown', (e) => { if (e.key === 'Enter') submitGuestModal(); });

    // Party Controls & Zero-Login Join Flow
    const startHostFlow = () => {
      const code = String(Math.floor(1000 + Math.random() * 9000));
      const typed = $('nickInput')?.value?.trim();
      if (typed && validateGuestName(typed).ok) {
        guest.name = validateGuestName(typed).value;
        guest.customized = true;
        saveJson(LS.GUEST, guest);
        renderGuestUi();
        party.connectRoom(code, true);
      } else if (!guest.customized) {
        openGuestModal({ mode: 'host', title: 'Host Listening Party', confirmLabel: 'Start Room →', onConfirm: () => party.connectRoom(code, true) });
      } else {
        party.connectRoom(code, true);
      }
    };

    const startJoinFlow = (prefillCode) => {
      const clean = String(prefillCode || '').replace(/\D/g, '').slice(0, 4);
      const typed = $('nickInput')?.value?.trim();
      if (typed && validateGuestName(typed).ok && /^\d{4}$/.test(clean)) {
        guest.name = validateGuestName(typed).value;
        guest.customized = true;
        saveJson(LS.GUEST, guest);
        renderGuestUi();
        party.connectRoom(clean, false);
        return;
      }
      openGuestModal({
        mode: 'join',
        title: /^\d{4}$/.test(clean) ? `Join Party ${clean}` : 'Join Listening Party',
        prefillCode: clean,
        confirmLabel: 'Join Room →',
        onConfirm: (_, validCode) => party.connectRoom(validCode, false)
      });
    };

    $('heroOpenPartyBtn')?.addEventListener('click', startHostFlow);
    $('hostPartyBtn')?.addEventListener('click', startHostFlow);
    $('heroJoinBtn')?.addEventListener('click', () => startJoinFlow($('heroPartyInput')?.value));
    $('joinPartyBtn')?.addEventListener('click', () => startJoinFlow($('codeInput')?.value));
    $('pChangeNameBtn')?.addEventListener('click', () => openGuestModal({ mode: 'rename', title: 'Edit Display Name', confirmLabel: 'Save →' }));
    $('leavePartyBtn')?.addEventListener('click', () => party.leave(false));
    $('copyInviteBtn')?.addEventListener('click', async () => {
      const url = buildShareLink();
      await copyText(url);
      toast(`Invite link for Room ${party.code} copied!`, 'ok');
    });
    $('pAutoApproveBtn')?.addEventListener('click', () => {
      party.djOpen = !party.djOpen;
      party.renderActiveUi();
      party.publishState(true);
    });
    $('pResyncBtn')?.addEventListener('click', () => {
      if (party.isHost) party.publishState(true);
      else party.publishEvent({ type: 'history_req', senderId: guest.sessionId, sessionId: guest.sessionId, sender: guest.name, sentAtMs: Date.now() }, 0);
      toast('Synced with Party Room', 'ok');
    });

    // Party Subtabs
    document.querySelectorAll('[data-ptab]').forEach((tabBtn) => {
      tabBtn.addEventListener('click', () => {
        const target = tabBtn.getAttribute('data-ptab');
        document.querySelectorAll('[data-ptab]').forEach((b) => b.classList.toggle('active', b.getAttribute('data-ptab') === target));
        $('pPanelChat')?.classList.toggle('hidden', target !== 'chat');
        $('pPanelPlaylist')?.classList.toggle('hidden', target !== 'playlist');
        $('pPanelSuggest')?.classList.toggle('hidden', target !== 'suggest');
        $('pPanelRequests')?.classList.toggle('hidden', target !== 'requests');
      });
    });

    // Party Chat Composer + Emoji Tray + Reply
    $('chatForm')?.addEventListener('submit', (e) => {
      e.preventDefault();
      const inp = $('chatInput');
      if (!inp) return;
      const txt = inp.value.trim();
      if (!txt) return;
      inp.value = '';
      party.sendChat(txt, party.attachedTrack);
      party.attachedTrack = null;
    });
    $('pEmojiToggleBtn')?.addEventListener('click', () => $('pEmojiTray')?.classList.toggle('hidden'));
    $('pEmojiTray')?.querySelectorAll('[data-emoji]').forEach((b) => {
      b.addEventListener('click', () => {
        const emoji = b.getAttribute('data-emoji');
        if (party.code) {
          party.publishEvent({ id: `rx_${guest.sessionId}_${Date.now()}`, type: 'reaction', kind: emoji, senderId: guest.sessionId, sessionId: guest.sessionId, sender: guest.name, sentAtMs: Date.now() }, 0);
          party.appendSystem(`You reacted ${emoji}`);
        }
        $('pEmojiTray')?.classList.add('hidden');
      });
    });
    $('pReplyCancelBtn')?.addEventListener('click', () => {
      party.replyTarget = null;
      $('pReplyBanner')?.classList.add('hidden');
    });
    $('clearChatBtn')?.addEventListener('click', () => {
      if (!party.code) return;
      party.messages = [];
      party.seenIds.clear();
      party.persistChatCache();
      party.renderFeed();
      party.publishEvent({ id: `clr_${Date.now()}`, type: 'clear_chat', senderId: guest.sessionId, sessionId: guest.sessionId, sender: guest.name, sentAtMs: Date.now() }, 1);
    });
    $('pAttachSongBtn')?.addEventListener('click', () => {
      document.querySelector('[data-ptab="suggest"]')?.click();
    });
    $('partySongSearchBtn')?.addEventListener('click', async () => {
      const q = $('partySongQuery')?.value?.trim();
      if (!q) return;
      const resEl = $('partySearchResults');
      if (resEl) resEl.innerHTML = '<div class="skeleton-row"></div>';
      const [itRes, audRes] = await Promise.allSettled([fetchItunesSongs(q, 10), fetchAudius(q, 6)]);
      const items = [
        ...(itRes.status === 'fulfilled' ? itRes.value : []),
        ...(audRes.status === 'fulfilled' ? audRes.value : [])
      ];
      if (!resEl) return;
      resEl.innerHTML = items.length ? items.map((t, i) => `
        <div class="pending-item">
          <img src="${escapeHtml(t.imageUrl || 'icon.png')}" width="38" height="38" style="border-radius:8px;object-fit:cover;" alt="" />
          <div class="pending-item-meta"><strong>${escapeHtml(t.title)}</strong><span>${escapeHtml(t.artist)}</span></div>
          <button class="btn primary" data-p-sug="${i}" type="button">${party.isHost ? 'Play' : 'Suggest'}</button>
        </div>`).join('') : '<div class="chat-system">No matches found.</div>';
      resEl.querySelectorAll('[data-p-sug]').forEach((b) => {
        b.addEventListener('click', () => {
          const item = items[Number(b.getAttribute('data-p-sug'))];
          if (item) party.suggestTrack(item);
        });
      });
    });

    $('pHostAlertPlayBtn')?.addEventListener('click', () => {
      const first = party.pending.shift();
      party.renderPending();
      $('pHostAlertBanner')?.classList.add('hidden');
      if (first?.track) enqueueAndPlayInParty(first.track, true);
    });
    $('pHostAlertQueueBtn')?.addEventListener('click', () => {
      const first = party.pending.shift();
      party.renderPending();
      $('pHostAlertBanner')?.classList.add('hidden');
      if (first?.track) {
        enqueueAndPlayInParty(first.track, false);
        toast(`Queued "${first.track.title}"`);
      }
    });

    // Library tabs + Showcase Lightbox + Build Command
    document.querySelectorAll('[data-libtab]').forEach((b) => {
      b.addEventListener('click', () => renderLibrary(b.getAttribute('data-libtab')));
    });
    document.querySelectorAll('[data-full-shot]').forEach((card) => {
      card.addEventListener('click', () => {
        if ($('lightboxImg')) $('lightboxImg').src = card.getAttribute('data-full-shot');
        if ($('lightboxCaption')) $('lightboxCaption').textContent = card.getAttribute('data-caption') || '';
        $('shotLightbox')?.classList.add('open');
      });
    });
    $('lightboxClose')?.addEventListener('click', () => $('shotLightbox')?.classList.remove('open'));
    $('copyBuildBtn')?.addEventListener('click', async () => {
      await copyText('./gradlew :app:assembleRelease');
      toast('Copied Gradle command!', 'ok');
    });

    // Live Audio banner notices (honest capability status)
    $('hostLiveAudioBtn')?.addEventListener('click', () => toast('Voice mic is supported natively inside the Android DotMelo App.'));
    $('liveAudioMuteBtn')?.addEventListener('click', () => toast('Room chat & synced playback are active.'));
    $('liveAudioJoinBtn')?.addEventListener('click', () => toast('Join audio natively in the DotMelo Android App.'));

    // Auto-reconnect MQTT brokers cleanly when device wakes or returns online
    window.addEventListener('online', () => {
      if (party.code) party.brokerLinks.forEach((b) => { if (!b.connected) b.connect(); });
    });
    document.addEventListener('visibilitychange', () => {
      if (!document.hidden && party.code) {
        party.brokerLinks.forEach((b) => { if (!b.connected) b.connect(); });
      }
    });
    window.addEventListener('beforeunload', () => party.leave(true));
  }

  async function boot() {
    bindSettingsStudio();
    bindCarouselControls();
    bindMediaEvents();
    bindAllControls();
    registerPwaAndHooks();
    party.renderActiveUi();
    await checkLocalProxy();

    const params = new URLSearchParams(window.location.search);
    const inviteCode = params.get('party');
    const qParam = params.get('q');

    await searchCatalog(qParam || 'Arijit Singh Hindi Hits', qParam ? `Results: ${qParam}` : 'Trending Catalog');

    if (inviteCode && /^\d{4}$/.test(inviteCode)) {
      if ($('androidAppBanner')) {
        $('androidAppBanner').classList.remove('hidden');
        if ($('bannerPartyTitle')) $('bannerPartyTitle').textContent = `Invite to Party Room ${inviteCode}`;
        if ($('openAndroidAppLink')) $('openAndroidAppLink').href = `dotwave://party?code=${inviteCode}`;
      }
      $('stayWebBtn')?.addEventListener('click', () => $('androidAppBanner')?.classList.add('hidden'));
      openGuestModal({
        mode: 'join',
        title: `Join Party Room ${inviteCode}`,
        prefillCode: inviteCode,
        confirmLabel: 'Join Party →',
        onConfirm: (_, validCode) => party.connectRoom(validCode, false)
      });
    }
  }

  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', boot);
  else boot();
})();
