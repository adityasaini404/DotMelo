const REPO_CONFIG = {
  // Automatically detects GitHub owner/repo on *.github.io, with clean fallback for local preview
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

// Wire dynamic GitHub URLs
document.querySelectorAll("[data-gh-repo]").forEach((el) => {
  el.href = repoUrl;
});
document.querySelectorAll("[data-gh-release]").forEach((el) => {
  el.href = releasesPageUrl;
});
document.querySelectorAll("[data-gh-issues]").forEach((el) => {
  el.href = issuesUrl;
});

const cloneCmdEl = document.getElementById("cloneCommand");
if (cloneCmdEl) {
  cloneCmdEl.textContent = `git clone ${repoUrl}.git\ncd ${repo}\ncp local.properties.template local.properties\n./gradlew :app:assembleDebug`;
}

// Fetch live APK release info from GitHub Releases API
async function hydrateLatestRelease() {
  const versionPill = document.getElementById("releaseVersionPill");
  const sizePill = document.getElementById("releaseSizePill");
  const primaryBtns = document.querySelectorAll("[data-gh-download]");

  if (owner === "OWNER") {
    if (versionPill) versionPill.textContent = "Release: v1.0.0";
    return;
  }

  try {
    const resp = await fetch(`https://api.github.com/repos/${owner}/${repo}/releases/latest`);
    if (!resp.ok) throw new Error("No release yet");
    const data = await resp.json();
    const tag = data.tag_name || "v1.0.0";
    const assets = Array.isArray(data.assets) ? data.assets : [];
    const apkAsset = assets.find((a) => (a.name || "").endsWith(".apk"));

    if (versionPill) versionPill.textContent = `Latest: ${tag}`;
    if (apkAsset) {
      const mb = (apkAsset.size / (1024 * 1024)).toFixed(1);
      if (sizePill) sizePill.textContent = `Universal APK • ${mb} MB`;
      primaryBtns.forEach((btn) => {
        btn.href = apkAsset.browser_download_url;
        btn.setAttribute("download", apkAsset.name);
      });
    } else if (sizePill) {
      sizePill.textContent = "Available on GitHub Releases";
    }
  } catch (_) {
    if (versionPill) versionPill.textContent = "Release: v1.0.0";
    if (sizePill) sizePill.textContent = "Universal APK (Android 6.0+)";
  }
}
hydrateLatestRelease();

// Interactive Phone Preview Mode Switcher
const previewModes = {
  player: {
    badge: "320KBPS • DOT MATRIX",
    title: "Apna Bana Le",
    sub: "Arijit Singh • 8D Spatial ON",
    artLabel: "NOW PLAYING",
    icon: "▶"
  },
  reels: {
    badge: "1080P HD • FULL FRAME",
    title: "Video Reel Flow",
    sub: "Synced Timestamp • Crisp HD",
    artLabel: "FULL VIDEO REEL",
    icon: "⤢"
  },
  audiolab: {
    badge: "AUDIO LAB 2.0 DSP",
    title: "Spatial & Bass Studio",
    sub: "8D Stereo + Slowed / Nightcore",
    artLabel: "5-BAND DSP ACTIVE",
    icon: "◈"
  },
  artist: {
    badge: "● VERIFIED ARTIST",
    title: "Arijit Singh",
    sub: "Discography • Albums • Wiki Bio",
    artLabel: "ARTIST PROFILE",
    icon: "✓"
  },
  dna: {
    badge: "SONG DNA ✦",
    title: "Behind The Song",
    sub: "Track Story & Multi-Source Lyrics",
    artLabel: "WIKIPEDIA + TTML",
    icon: "✦"
  }
};

const pBadge = document.getElementById("phoneBadge");
const pTitle = document.getElementById("phoneTitle");
const pSub = document.getElementById("phoneSub");
const pArtLabel = document.getElementById("phoneArtLabel");
const pPlayIcon = document.getElementById("phonePlayIcon");

document.querySelectorAll("[data-preview]").forEach((btn) => {
  btn.addEventListener("click", () => {
    document.querySelectorAll("[data-preview]").forEach((b) => b.classList.remove("active"));
    btn.classList.add("active");
    const spec = previewModes[btn.dataset.preview];
    if (!spec) return;
    if (pBadge) pBadge.textContent = spec.badge;
    if (pTitle) pTitle.textContent = spec.title;
    if (pSub) pSub.textContent = spec.sub;
    if (pArtLabel) pArtLabel.textContent = spec.artLabel;
    if (pPlayIcon) pPlayIcon.textContent = spec.icon;
  });
});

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

// Copy build command button
const copyBtn = document.getElementById("copyBuildBtn");
if (copyBtn && cloneCmdEl) {
  copyBtn.addEventListener("click", async () => {
    try {
      await navigator.clipboard.writeText(cloneCmdEl.textContent);
      copyBtn.textContent = "Copied ✓";
      setTimeout(() => { copyBtn.textContent = "Copy"; }, 1800);
    } catch (_) {
      copyBtn.textContent = "Select & Copy";
    }
  });
}
