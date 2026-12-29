const REPO_CONFIG = {
  defaultOwner: "adityasaini404",
  defaultRepo: "DotMelo"
};

function resolveRepoCoords() {
  const host = window.location.hostname;
  const parts = window.location.pathname.split("/").filter(Boolean);
  if (host.endsWith(".github.io")) {
    const owner = host.replace(".github.io", "");
    const repo = parts[0] || REPO_CONFIG.defaultRepo;
    return { owner, repo };
  }
  return { owner: REPO_CONFIG.defaultOwner, repo: REPO_CONFIG.defaultRepo };
}

const { owner, repo } = resolveRepoCoords();
const repoUrl = `https://github.com/${owner}/${repo}`;
const releasesPageUrl = `${repoUrl}/releases/latest`;
const issuesUrl = `${repoUrl}/issues`;

// Apply theme toggle
const rootEl = document.documentElement;
const themeToggle = document.getElementById("themeToggle");
const savedTheme = localStorage.getItem("dotmelo_site_theme") || "dark";
rootEl.setAttribute("data-theme", savedTheme);
if (themeToggle) {
  themeToggle.textContent = savedTheme === "light" ? "● DARK" : "○ LIGHT";
  themeToggle.addEventListener("click", () => {
    const cur = rootEl.getAttribute("data-theme") === "light" ? "light" : "dark";
    const next = cur === "light" ? "dark" : "light";
    rootEl.setAttribute("data-theme", next);
    localStorage.setItem("dotmelo_site_theme", next);
    themeToggle.textContent = next === "light" ? "● DARK" : "○ LIGHT";
  });
}

// Render Dot-Matrix Hero Spectrum Bars
const dotEqBars = document.getElementById("dotEqBars");
if (dotEqBars) {
  for (let i = 0; i < 22; i++) {
    const b = document.createElement("span");
    b.className = "dot-bar";
    b.style.animationDelay = `${(i * 0.08).toFixed(2)}s`;
    b.style.animationDuration = `${(0.75 + (i % 5) * 0.16).toFixed(2)}s`;
    dotEqBars.appendChild(b);
  }
}

// Wire dynamic GitHub URLs
document.querySelectorAll("[data-gh-repo]").forEach((el) => { el.href = repoUrl; });
document.querySelectorAll("[data-gh-release]").forEach((el) => { el.href = releasesPageUrl; });
document.querySelectorAll("[data-gh-issues]").forEach((el) => { el.href = issuesUrl; });

const cloneCmdEl = document.getElementById("cloneCommand");
if (cloneCmdEl) {
  cloneCmdEl.textContent = `git clone ${repoUrl}.git\ncd ${repo}\ncp local.properties.template local.properties\n./gradlew :app:assembleRelease`;
}

// Fetch live multi-ABI APK release assets
async function hydrateLatestRelease() {
  const versionPill = document.getElementById("releaseVersionPill");
  const sizePill = document.getElementById("releaseSizePill");
  const heroVersionTag = document.getElementById("heroVersionTag");
  const primaryBtns = document.querySelectorAll("[data-gh-download-primary]");
  const abiCards = document.querySelectorAll("#abiDownloadGrid [data-abi]");

  try {
    const resp = await fetch(`https://api.github.com/repos/${owner}/${repo}/releases/latest`);
    if (!resp.ok) throw new Error("Release not published yet");
    const data = await resp.json();
    const tag = data.tag_name || "v1.1.0";
    const assets = Array.isArray(data.assets) ? data.assets : [];

    if (versionPill) versionPill.textContent = `Latest: ${tag}`;
    if (heroVersionTag) heroVersionTag.textContent = tag;

    const findAsset = (abi) =>
      assets.find((a) => {
        const name = (a.name || "").toLowerCase();
        if (abi.endsWith(".html")) return name.endsWith(".html") && name.includes("laptop");
        return name.endsWith(".apk") && name.includes(abi.toLowerCase());
      });

    const primaryAsset = findAsset("arm64-v8a") || findAsset("universal") || assets.find((a) => (a.name || "").toLowerCase().endsWith(".apk"));
    if (primaryAsset) {
      const mb = (primaryAsset.size / (1024 * 1024)).toFixed(1);
      if (sizePill) sizePill.textContent = `ARM64 • ${mb} MB (R8 Shrunk)`;
      primaryBtns.forEach((btn) => {
        btn.href = primaryAsset.browser_download_url;
        btn.setAttribute("download", primaryAsset.name);
      });
    }

    abiCards.forEach((card) => {
      const abi = card.dataset.abi;
      if (!abi) return;
      const asset = findAsset(abi);
      const sizeEl = card.querySelector("[data-abi-size]");
      if (asset) {
        card.href = asset.browser_download_url;
        card.setAttribute("download", asset.name);
        if (sizeEl) {
          sizeEl.textContent = asset.name.endsWith(".html")
            ? "Launcher HTML ⬇"
            : `${(asset.size / (1024 * 1024)).toFixed(1)} MB ⬇`;
        }
      } else {
        card.href = releasesPageUrl;
        if (sizeEl) sizeEl.textContent = "GitHub Releases ↗";
      }
    });
  } catch (_) {
    if (versionPill) versionPill.textContent = "Release: v1.1.0";
    if (sizePill) sizePill.textContent = "R8 Shrunk • Multi-ABI Splits";
  }
}
hydrateLatestRelease();

// Interactive Hero Phone Screenshot Switcher
const heroPhoneShot = document.getElementById("heroPhoneShot");
document.querySelectorAll("[data-shot]").forEach((btn) => {
  btn.addEventListener("click", () => {
    document.querySelectorAll("[data-shot]").forEach((b) => b.classList.remove("active"));
    btn.classList.add("active");
    if (heroPhoneShot) {
      heroPhoneShot.style.opacity = "0.35";
      setTimeout(() => {
        heroPhoneShot.src = btn.dataset.shot;
        heroPhoneShot.alt = `DotMelo — ${btn.dataset.label || "App Preview"}`;
        heroPhoneShot.style.opacity = "1";
      }, 120);
    }
  });
});

// Screenshot Lightbox Modal
const lightbox = document.getElementById("shotLightbox");
const lightboxImg = document.getElementById("lightboxImg");
const lightboxCaption = document.getElementById("lightboxCaption");
const lightboxClose = document.getElementById("lightboxClose");

document.querySelectorAll("[data-full-shot]").forEach((card) => {
  card.addEventListener("click", () => {
    if (!lightbox || !lightboxImg) return;
    lightboxImg.src = card.dataset.fullShot;
    if (lightboxCaption) lightboxCaption.textContent = card.dataset.caption || "";
    lightbox.classList.add("open");
    lightbox.setAttribute("aria-hidden", "false");
  });
});

function closeLightbox() {
  if (!lightbox) return;
  lightbox.classList.remove("open");
  lightbox.setAttribute("aria-hidden", "true");
}
if (lightboxClose) lightboxClose.addEventListener("click", closeLightbox);
if (lightbox) {
  lightbox.addEventListener("click", (e) => { if (e.target === lightbox) closeLightbox(); });
}
document.addEventListener("keydown", (e) => { if (e.key === "Escape") closeLightbox(); });

// Interactive Launcher Icon Accent Switcher
document.querySelectorAll(".app-icon-tile").forEach((tile) => {
  tile.addEventListener("click", () => {
    document.querySelectorAll(".app-icon-tile").forEach((t) => t.classList.remove("active"));
    tile.classList.add("active");
    const accent = tile.dataset.accent;
    if (accent) {
      rootEl.style.setProperty("--accent", accent);
      rootEl.style.setProperty("--accent-soft", `${accent}24`);
    }
  });
});

// Copy buttons
const copyBtn = document.getElementById("copyBuildBtn");
if (copyBtn && cloneCmdEl) {
  copyBtn.addEventListener("click", async () => {
    try {
      await navigator.clipboard.writeText(cloneCmdEl.textContent);
      copyBtn.textContent = "Copied ✓";
      setTimeout(() => { copyBtn.textContent = "Copy"; }, 1800);
    } catch (_) {}
  });
}

const copyRepoUrlBtn = document.getElementById("copyRepoUrlBtn");
if (copyRepoUrlBtn) {
  copyRepoUrlBtn.addEventListener("click", async () => {
    try {
      await navigator.clipboard.writeText(repoUrl);
      copyRepoUrlBtn.textContent = "Copied ✓";
      setTimeout(() => { copyRepoUrlBtn.textContent = "Copy Repo URL"; }, 1800);
    } catch (_) {}
  });
}

const shareAppBtn = document.getElementById("shareAppBtn");
if (shareAppBtn) {
  shareAppBtn.addEventListener("click", async () => {
    const shareUrl = `https://${owner}.github.io/${repo}/`;
    if (navigator.share) {
      try {
        await navigator.share({
          title: "DotMelo — Open-Source Music & Listening Party Studio",
          text: "Download DotMelo for Android or launch the installable Web Music Player:",
          url: shareUrl
        });
        return;
      } catch (_) {}
    }
    try {
      await navigator.clipboard.writeText(shareUrl);
      shareAppBtn.textContent = "Copied ✓";
      setTimeout(() => { shareAppBtn.textContent = "Share ↗"; }, 1800);
    } catch (_) {}
  });
}

// Note: Intentionally NO manifest / PWA capture here on index.html so the main site
// always opens cleanly in your browser window, while player.html alone is installable/pinnable!
const heroPartyCodeInput = document.getElementById("heroPartyCodeInput");
const heroJoinPartyBtn = document.getElementById("heroJoinPartyBtn");
function goHeroParty() {
  const code = (heroPartyCodeInput?.value || "").replace(/\D/g, "");
  window.location.href = code.length === 4 ? `player.html?party=${code}` : "player.html";
}
if (heroJoinPartyBtn) heroJoinPartyBtn.addEventListener("click", goHeroParty);
if (heroPartyCodeInput) heroPartyCodeInput.addEventListener("keydown", (e) => { if (e.key === "Enter") goHeroParty(); });
