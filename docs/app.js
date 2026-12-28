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
  cloneCmdEl.textContent = `git clone ${repoUrl}.git\ncd ${repo}\ncp local.properties.template local.properties\n./gradlew :app:assembleRelease`;
}

// Fetch live multi-ABI APK release assets from GitHub Releases API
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

    const arm64Asset = findAsset("arm64-v8a");
    const universalAsset = findAsset("universal") || assets.find((a) => (a.name || "").toLowerCase().endsWith(".apk"));
    const primaryAsset = arm64Asset || universalAsset;

    if (primaryAsset) {
      const mb = (primaryAsset.size / (1024 * 1024)).toFixed(1);
      if (sizePill) sizePill.textContent = `ARM64 • ${mb} MB (R8 Shrunk)`;
      primaryBtns.forEach((btn) => {
        btn.href = primaryAsset.browser_download_url;
        btn.setAttribute("download", primaryAsset.name);
      });
    } else if (sizePill) {
      sizePill.textContent = "Available on GitHub Releases";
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
          if (asset.name.endsWith(".html")) {
            sizeEl.textContent = "Launcher HTML ⬇";
          } else {
            const mb = (asset.size / (1024 * 1024)).toFixed(1);
            sizeEl.textContent = `${mb} MB ⬇`;
          }
        }
      } else {
        card.href = releasesPageUrl;
        if (sizeEl) sizeEl.textContent = "GitHub Releases ↗";
      }
    });
  } catch (_) {
    // Graceful fallback before latest GitHub Release is published
    if (versionPill) versionPill.textContent = "Release: v1.1.0";
    if (sizePill) sizePill.textContent = "R8 Shrunk • Multi-ABI Splits";
    primaryBtns.forEach((btn) => {
      btn.href = releasesPageUrl;
    });
    abiCards.forEach((card) => {
      card.href = releasesPageUrl;
    });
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
  lightbox.addEventListener("click", (e) => {
    if (e.target === lightbox) closeLightbox();
  });
}
document.addEventListener("keydown", (e) => {
  if (e.key === "Escape") closeLightbox();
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

// Copy repo URL for Obtainium / third-party updaters
const copyRepoUrlBtn = document.getElementById("copyRepoUrlBtn");
if (copyRepoUrlBtn) {
  copyRepoUrlBtn.addEventListener("click", async () => {
    try {
      await navigator.clipboard.writeText(repoUrl);
      copyRepoUrlBtn.textContent = "Repo Copied ✓";
      setTimeout(() => { copyRepoUrlBtn.textContent = "Copy Repo Link"; }, 1800);
    } catch (_) {
      copyRepoUrlBtn.textContent = repoUrl;
    }
  });
}

// Native Share / Copy Official Website Link
const shareAppBtn = document.getElementById("shareAppBtn");
if (shareAppBtn) {
  shareAppBtn.addEventListener("click", async () => {
    const shareUrl = `https://${owner}.github.io/${repo}/`;
    if (navigator.share) {
      try {
        await navigator.share({
          title: "DotMelo — Open-Source Music for Android, Windows & Web",
          text: "Download DotMelo for Android (.apk), Windows Laptop (.exe) or open the live Web & Party Player:",
          url: shareUrl
        });
        return;
      } catch (_) {}
    }
    try {
      await navigator.clipboard.writeText(shareUrl);
      shareAppBtn.textContent = "Link Copied ✓";
      setTimeout(() => { shareAppBtn.textContent = "Share ↗"; }, 1800);
    } catch (_) {
      shareAppBtn.textContent = "Copy URL";
    }
  });
}

// Register PWA Service Worker & Quick Laptop Install + Hero Party Join
if ("serviceWorker" in navigator && location.protocol.startsWith("http")) {
  navigator.serviceWorker.register("./sw.js").catch(() => {});
}
let siteDeferredPrompt = null;
const heroInstallBtn = document.getElementById("heroInstallBtn");
window.addEventListener("beforeinstallprompt", (e) => {
  e.preventDefault();
  siteDeferredPrompt = e;
  if (heroInstallBtn) heroInstallBtn.innerHTML = "<span>⊕ Install / Pin Laptop App</span>";
});
if (heroInstallBtn) {
  heroInstallBtn.addEventListener("click", async () => {
    if (siteDeferredPrompt) {
      siteDeferredPrompt.prompt();
      await siteDeferredPrompt.userChoice;
      siteDeferredPrompt = null;
    } else {
      window.location.href = "player.html";
    }
  });
}

const heroPartyCodeInput = document.getElementById("heroPartyCodeInput");
const heroJoinPartyBtn = document.getElementById("heroJoinPartyBtn");
function goHeroParty() {
  const code = (heroPartyCodeInput?.value || "").replace(/\D/g, "");
  if (code.length !== 4) {
    window.location.href = "player.html";
    return;
  }
  window.location.href = `player.html?party=${code}`;
}
if (heroJoinPartyBtn) heroJoinPartyBtn.addEventListener("click", goHeroParty);
if (heroPartyCodeInput) heroPartyCodeInput.addEventListener("keydown", (e) => { if (e.key === "Enter") goHeroParty(); });
