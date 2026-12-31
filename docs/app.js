(() => {
  const OWNER = 'adityasaini404';
  const REPO = 'DotMelo';
  const LATEST_URL = `https://github.com/${OWNER}/${REPO}/releases/latest`;
  const THEME_KEY = 'dotmelo_site_theme';

  // Theme init
  const htmlEl = document.documentElement;
  const savedTheme = localStorage.getItem(THEME_KEY);
  if (savedTheme === 'light' || savedTheme === 'dark') {
    htmlEl.setAttribute('data-theme', savedTheme);
  }

  const themeBtn = document.getElementById('themeToggleBtn');
  if (themeBtn) {
    themeBtn.addEventListener('click', () => {
      const next = htmlEl.getAttribute('data-theme') === 'light' ? 'dark' : 'light';
      htmlEl.setAttribute('data-theme', next);
      localStorage.setItem(THEME_KEY, next);
    });
  }

  // Mobile drawer
  const mobileBtn = document.getElementById('mobileMenuBtn');
  const mobileDrawer = document.getElementById('mobileDrawer');
  if (mobileBtn && mobileDrawer) {
    mobileBtn.addEventListener('click', () => mobileDrawer.classList.toggle('hidden'));
    mobileDrawer.querySelectorAll('a').forEach((a) => {
      a.addEventListener('click', () => mobileDrawer.classList.add('hidden'));
    });
  }

  // Party deep-link fallback banner (?party=XXXX)
  const params = new URLSearchParams(window.location.search);
  const partyCode = (params.get('party') || params.get('code') || '').replace(/\D/g, '');
  if (partyCode.length === 4) {
    const banner = document.getElementById('partyInviteBanner');
    const codeSpan = document.getElementById('partyInviteCode');
    const openBtn = document.getElementById('openPartyAppBtn');
    if (banner && codeSpan && openBtn) {
      codeSpan.textContent = partyCode;
      openBtn.href = `dotmelo://party/${partyCode}`;
      banner.classList.remove('hidden');
    }
  }

  // Toast helper
  let toastTimer = null;
  function showToast(msg) {
    const bar = document.getElementById('toastBar');
    if (!bar) return;
    bar.textContent = msg;
    bar.classList.remove('hidden');
    clearTimeout(toastTimer);
    toastTimer = setTimeout(() => bar.classList.add('hidden'), 2400);
  }

  // Copy build commands
  const copyBtn = document.getElementById('copyBuildBtn');
  const buildBox = document.getElementById('buildCmdBox');
  if (copyBtn && buildBox) {
    copyBtn.addEventListener('click', async () => {
      try {
        await navigator.clipboard.writeText(buildBox.textContent.trim());
        showToast('Build commands copied!');
      } catch {
        showToast('Copy failed — select commands manually.');
      }
    });
  }

  // Screenshot lightbox
  const shots = Array.from(document.querySelectorAll('[data-full]'));
  const lightbox = document.getElementById('shotLightbox');
  const lbImg = document.getElementById('lightboxImg');
  const lbCap = document.getElementById('lightboxCaption');
  const lbClose = document.getElementById('lightboxClose');
  const lbPrev = document.getElementById('lightboxPrev');
  const lbNext = document.getElementById('lightboxNext');
  let activeShotIndex = 0;

  function openLightbox(idx) {
    if (!shots.length || !lightbox || !lbImg || !lbCap) return;
    activeShotIndex = (idx + shots.length) % shots.length;
    const el = shots[activeShotIndex];
    lbImg.src = el.getAttribute('data-full') || '';
    lbCap.textContent = el.getAttribute('data-caption') || '';
    lightbox.classList.remove('hidden');
    lightbox.setAttribute('aria-hidden', 'false');
  }

  function closeLightbox() {
    if (!lightbox) return;
    lightbox.classList.add('hidden');
    lightbox.setAttribute('aria-hidden', 'true');
  }

  shots.forEach((el, idx) => {
    el.addEventListener('click', () => openLightbox(idx));
  });
  lbClose?.addEventListener('click', closeLightbox);
  lbPrev?.addEventListener('click', () => openLightbox(activeShotIndex - 1));
  lbNext?.addEventListener('click', () => openLightbox(activeShotIndex + 1));
  lightbox?.addEventListener('click', (e) => {
    if (e.target === lightbox) closeLightbox();
  });
  document.addEventListener('keydown', (e) => {
    if (!lightbox || lightbox.classList.contains('hidden')) return;
    if (e.key === 'Escape') closeLightbox();
    if (e.key === 'ArrowLeft') openLightbox(activeShotIndex - 1);
    if (e.key === 'ArrowRight') openLightbox(activeShotIndex + 1);
  });

  // Live GitHub Release APK Hydration
  function formatBytes(bytes) {
    if (!bytes || bytes <= 0) return 'Direct APK';
    return `${(bytes / (1024 * 1024)).toFixed(1)} MB`;
  }

  async function hydrateLatestRelease() {
    try {
      const res = await fetch(`https://api.github.com/repos/${OWNER}/${REPO}/releases/latest`);
      if (!res.ok) return;
      const rel = await res.json();
      const tag = rel.tag_name || 'v1.5.0';
      const versionBadge = document.getElementById('heroVersionBadge');
      const releasePill = document.getElementById('releaseTagPill');
      if (versionBadge) versionBadge.textContent = `${tag} • OPEN SOURCE`;
      if (releasePill) releasePill.textContent = `${tag} • Live GitHub Release`;

      const assets = Array.isArray(rel.assets) ? rel.assets : [];
      document.querySelectorAll('.abi-card[data-abi]').forEach((card) => {
        const abi = card.getAttribute('data-abi');
        const asset = assets.find((a) => (a.name || '').toLowerCase().includes(abi.toLowerCase()) && (a.name || '').endsWith('.apk'));
        if (!asset) return;
        card.setAttribute('href', asset.browser_download_url || LATEST_URL);
        const sizeEl = card.querySelector('[data-size]');
        const dlEl = card.querySelector('[data-downloads]');
        if (sizeEl) sizeEl.textContent = formatBytes(asset.size);
        if (dlEl && typeof asset.download_count === 'number') {
          dlEl.textContent = `${asset.download_count} DLs ⬇`;
        }
        if (abi === 'arm64-v8a') {
          const heroDl = document.getElementById('heroPrimaryDownloadBtn');
          if (heroDl && asset.browser_download_url) {
            heroDl.setAttribute('href', asset.browser_download_url);
          }
        }
      });

      const shaAsset = assets.find((a) => (a.name || '').toUpperCase().includes('SHA256SUMS'));
      const shaLink = document.getElementById('shaLink');
      if (shaAsset && shaLink) {
        shaLink.setAttribute('href', shaAsset.browser_download_url);
      }
    } catch {
      // Static fallback links remain active
    }
  }

  hydrateLatestRelease();
})();
