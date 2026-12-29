#!/usr/bin/env node
import http from "node:http";
import https from "node:https";
import fs from "node:fs";
import path from "node:path";
import crypto from "node:crypto";
import { spawn } from "node:child_process";
import { fileURLToPath } from "node:url";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const repoRoot = path.resolve(__dirname, "..");
const docsDir = path.join(repoRoot, "docs");
const DEFAULT_PORT = Number(process.env.PORT) || 48480;
const DES_KEY = Buffer.from("38346591", "ascii");
const CHROME_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/141.0.0.0 Safari/537.36";

function decodeHtml(str = "") {
  return String(str)
    .replace(/&quot;/g, '"')
    .replace(/&#039;|&apos;/g, "'")
    .replace(/&amp;/g, "&")
    .replace(/&lt;/g, "<")
    .replace(/&gt;/g, ">")
    .trim();
}

export function decodeJioSaavnUrl(encrypted = "") {
  const raw = String(encrypted || "").trim();
  if (!raw) return "";
  try {
    const decipher = crypto.createDecipheriv("des-ecb", DES_KEY, null);
    decipher.setAutoPadding(true);
    let out = decipher.update(raw, "base64", "utf8");
    out += decipher.final("utf8");
    return out.trim().replace(/^http:\/\//i, "https://");
  } catch {
    return "";
  }
}

function httpGetText(urlStr) {
  return new Promise((resolve, reject) => {
    const req = https.get(urlStr, { headers: { "User-Agent": CHROME_UA }, timeout: 10000 }, (res) => {
      if (res.statusCode >= 300 && res.statusCode < 400 && res.headers.location) {
        return resolve(httpGetText(res.headers.location));
      }
      let data = "";
      res.setEncoding("utf8");
      res.on("data", (chunk) => (data += chunk));
      res.on("end", () => resolve(data));
    });
    req.on("error", reject);
    req.on("timeout", () => req.destroy(new Error("timeout")));
  });
}

function httpPostJson(urlStr, bodyObj, headers = {}) {
  return new Promise((resolve, reject) => {
    const u = new URL(urlStr);
    const payload = JSON.stringify(bodyObj);
    const req = https.request(
      {
        hostname: u.hostname,
        path: u.pathname + u.search,
        method: "POST",
        timeout: 9000,
        headers: {
          "Content-Type": "application/json",
          "Content-Length": Buffer.byteLength(payload),
          "User-Agent": CHROME_UA,
          ...headers
        }
      },
      (res) => {
        let data = "";
        res.setEncoding("utf8");
        res.on("data", (chunk) => (data += chunk));
        res.on("end", () => {
          try { resolve(JSON.parse(data)); } catch { resolve(null); }
        });
      }
    );
    req.on("error", reject);
    req.on("timeout", () => req.destroy(new Error("timeout")));
    req.write(payload);
    req.end();
  });
}

async function resolveYoutubeVideoStreams(videoId, queryText = "") {
  let vid = String(videoId || "").replace(/[^A-Za-z0-9_-]/g, "");
  if (vid.length !== 11 && queryText) {
    vid = await findYoutubeVideoId(`${queryText} official video`);
  }
  if (vid.length !== 11) return { videoId: "", streams: [] };

  const clients = [
    {
      ua: "com.google.android.apps.youtube.vr.oculus/1.65.10 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip",
      hdrs: { "X-YouTube-Client-Name": "28", "X-YouTube-Client-Version": "1.65.10" },
      client: { clientName: "ANDROID_VR", clientVersion: "1.65.10", osName: "Android", osVersion: "12L", androidSdkVersion: 32, hl: "en", gl: "IN" }
    },
    {
      ua: "com.google.ios.youtube/21.03.1 (iPhone16,2; U; CPU iOS 18_2 like Mac OS X;)",
      hdrs: { "X-YouTube-Client-Name": "5", "X-YouTube-Client-Version": "21.03.1" },
      client: { clientName: "IOS", clientVersion: "21.03.1", osName: "iPhone", osVersion: "18.2.0.22C152", hl: "en", gl: "IN" }
    }
  ];

  const streams = [];
  const audioUrls = [];
  for (const cfg of clients) {
    try {
      const json = await httpPostJson(
        "https://www.youtube.com/youtubei/v1/player?prettyPrint=false",
        { videoId: vid, contentCheckOk: true, racyCheckOk: true, context: { client: cfg.client } },
        { "User-Agent": cfg.ua, ...cfg.hdrs }
      );
      if (json?.playabilityStatus?.status !== "OK") continue;
      const sd = json.streamingData || {};
      if (sd.hlsManifestUrl) {
        streams.push({ height: 720, label: "720p HLS", url: sd.hlsManifestUrl, isMuxed: true, isHls: true });
      }
      for (const f of sd.formats || []) {
        if (f.url && String(f.mimeType || "").includes("video/mp4")) {
          streams.push({ height: f.height || 360, label: `${f.height || 360}p MP4`, url: f.url, isMuxed: true, isHls: false });
        }
      }
      for (const f of sd.adaptiveFormats || []) {
        const mime = String(f.mimeType || "");
        if (!f.url) continue;
        if (mime.includes("video/mp4") && !mime.includes("av01")) {
          streams.push({ height: f.height || 480, label: `${f.height || 480}p H264`, url: f.url, isMuxed: false, isHls: false });
        } else if (mime.includes("audio/mp4")) {
          audioUrls.push({ bitrate: f.bitrate || 0, url: f.url });
        }
      }
      if (streams.length) break;
    } catch {}
  }
  audioUrls.sort((a, b) => b.bitrate - a.bitrate);
  return { videoId: vid, streams, audioUrl: audioUrls[0]?.url || "" };
}

async function searchCatalog(query, limit = 24) {
  const tracks = [];
  try {
    const saavnUrl = `https://www.jiosaavn.com/api.php?__call=search.getResults&_format=json&_marker=0&api_version=4&ctx=web6dot0&n=${limit}&q=${encodeURIComponent(query)}`;
    const json = JSON.parse(await httpGetText(saavnUrl));
    for (const o of json.results || []) {
      const more = o.more_info || {};
      const encUrl = more.encrypted_media_url || o.encrypted_media_url || "";
      const url96 = decodeJioSaavnUrl(encUrl);
      if (!o.id || !o.title || !url96) continue;
      const url320 = url96.includes("_96.") ? url96.replace("_96.", "_320.") : url96;
      const pa = more.artistMap?.primary_artists || [];
      const artist = pa.slice(0, 3).map((a) => decodeHtml(a.name)).filter(Boolean).join(", ") || decodeHtml(o.subtitle || "Artist");
      tracks.push({
        id: String(o.id),
        title: decodeHtml(o.title),
        artist,
        album: decodeHtml(more.album || ""),
        dur: Number(more.duration || o.duration || 0),
        img: String(o.image || "").replace(/^http:\/\//i, "https://").replace("150x150", "500x500").replace("50x50", "500x500"),
        streamUrl: url320,
        stag: "320KBPS"
      });
    }
  } catch {}

  if (tracks.length < 4) {
    try {
      const audUrl = `https://api.audius.co/v1/tracks/search?query=${encodeURIComponent(query)}&app_name=DotMelo&limit=12`;
      const aud = JSON.parse(await httpGetText(audUrl));
      for (const t of aud.data || []) {
        if (!t.id || !t.title) continue;
        tracks.push({
          id: `au_${t.id}`,
          title: t.title,
          artist: t.user?.name || "Audius Artist",
          album: "Audius HD",
          dur: Number(t.duration || 0),
          img: t.artwork?.["480x480"] || t.artwork?.["150x150"] || "",
          streamUrl: `https://api.audius.co/v1/tracks/${t.id}/stream?app_name=DotMelo`,
          stag: "AUDIUS MP3"
        });
      }
    } catch {}
  }
  return tracks;
}

async function findYoutubeVideoId(query) {
  if (!query) return "";
  try {
    const html = await httpGetText(`https://www.youtube.com/results?search_query=${encodeURIComponent(query)}`);
    const m = html.match(/"videoId":"([A-Za-z0-9_-]{11})"/);
    return m ? m[1] : "";
  } catch {
    return "";
  }
}

function sendJson(res, obj, status = 200) {
  const body = JSON.stringify(obj);
  res.writeHead(status, {
    "Content-Type": "application/json; charset=utf-8",
    "Access-Control-Allow-Origin": "*"
  });
  res.end(body);
}

function serveStatic(res, filePath, contentType) {
  fs.readFile(filePath, (err, data) => {
    if (err) {
      res.writeHead(404);
      res.end("Not found");
      return;
    }
    res.writeHead(200, { "Content-Type": contentType });
    res.end(data);
  });
}

function headersForMediaUrl(targetUrl) {
  const lower = String(targetUrl || "").toLowerCase();
  if (lower.includes("googlevideo.com")) {
    if (lower.includes("c=ios")) {
      return { "User-Agent": "com.google.ios.youtube/21.03.1 (iPhone16,2; U; CPU iOS 18_2 like Mac OS X;)" };
    }
    if (lower.includes("c=android_vr")) {
      return { "User-Agent": "com.google.android.apps.youtube.vr.oculus/1.65.10 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip" };
    }
  }
  if (lower.includes("saavn")) {
    return { "User-Agent": CHROME_UA, Referer: "https://www.jiosaavn.com/" };
  }
  return { "User-Agent": CHROME_UA };
}

function proxyStream(clientReq, clientRes, targetUrl) {
  if (!/^https?:\/\//i.test(targetUrl)) {
    clientRes.writeHead(400);
    clientRes.end("Invalid URL");
    return;
  }
  const u = new URL(targetUrl);
  const mod = u.protocol === "http:" ? http : https;
  const headers = headersForMediaUrl(targetUrl);
  if (clientReq.headers.range) headers.Range = clientReq.headers.range;
  const up = mod.request(targetUrl, { method: "GET", headers, timeout: 15000 }, (upRes) => {
    if (upRes.statusCode >= 300 && upRes.statusCode < 400 && upRes.headers.location) {
      return proxyStream(clientReq, clientRes, upRes.headers.location);
    }
    const outHeaders = {
      "Content-Type": upRes.headers["content-type"] || "video/mp4",
      "Access-Control-Allow-Origin": "*"
    };
    if (upRes.headers["content-length"]) outHeaders["Content-Length"] = upRes.headers["content-length"];
    if (upRes.headers["accept-ranges"]) outHeaders["Accept-Ranges"] = upRes.headers["accept-ranges"];
    if (upRes.headers["content-range"]) outHeaders["Content-Range"] = upRes.headers["content-range"];
    clientRes.writeHead(upRes.statusCode || 200, outHeaders);
    upRes.pipe(clientRes);
  });
  up.on("error", () => {
    if (!clientRes.headersSent) clientRes.writeHead(502);
    clientRes.end();
  });
  up.end();
}

function createServer() {
  return http.createServer(async (req, res) => {
    if (req.method === "OPTIONS") {
      res.writeHead(204, { "Access-Control-Allow-Origin": "*", "Access-Control-Allow-Headers": "*" });
      res.end();
      return;
    }
    const u = new URL(req.url || "/", "http://127.0.0.1");
    const p = u.pathname.toLowerCase();
    if (p === "/" || p === "/index.html") {
      return serveStatic(res, path.join(docsDir, "index.html"), "text/html; charset=utf-8");
    }
    if (p === "/player.html") return serveStatic(res, path.join(docsDir, "player.html"), "text/html; charset=utf-8");
    if (p === "/styles.css") return serveStatic(res, path.join(docsDir, "styles.css"), "text/css; charset=utf-8");
    if (p === "/app.js") return serveStatic(res, path.join(docsDir, "app.js"), "application/javascript; charset=utf-8");
    if (p === "/sw.js") return serveStatic(res, path.join(docsDir, "sw.js"), "application/javascript; charset=utf-8");
    if (p === "/social-preview.png") return serveStatic(res, path.join(docsDir, "social-preview.png"), "image/png");
    if (p === "/icon.png") return serveStatic(res, path.join(docsDir, "icon.png"), "image/png");
    if (p === "/icon-192.png") return serveStatic(res, path.join(docsDir, "icon-192.png"), "image/png");
    if (p === "/favicon.svg") return serveStatic(res, path.join(docsDir, "favicon.svg"), "image/svg+xml");
    if (p === "/manifest.webmanifest") return serveStatic(res, path.join(docsDir, "manifest.webmanifest"), "application/manifest+json");
    if (p === "/api/ping") return sendJson(res, { ok: true, platform: "node-desktop", version: "1.3.0" });
    if (p === "/api/search") return sendJson(res, await searchCatalog(u.searchParams.get("q") || "Trending Hindi Songs"));
    if (p === "/api/resolve") {
      const q = `${u.searchParams.get("title") || ""} ${u.searchParams.get("artist") || ""}`.trim();
      const hits = await searchCatalog(q, 3);
      return sendJson(res, hits[0] || {});
    }
    if (p === "/api/ytid") {
      return sendJson(res, { videoId: await findYoutubeVideoId(u.searchParams.get("q") || "") });
    }
    if (p === "/api/video") {
      return sendJson(res, await resolveYoutubeVideoStreams(u.searchParams.get("vid") || "", u.searchParams.get("q") || ""));
    }
    if (p === "/api/stream") return proxyStream(req, res, u.searchParams.get("url") || "");
    res.writeHead(404);
    res.end("Not found");
  });
}

function launchDesktopWindow(url) {
  const candidates = process.platform === "win32"
    ? [
        "C:\\Program Files (x86)\\Microsoft\\Edge\\Application\\msedge.exe",
        "C:\\Program Files\\Microsoft\\Edge\\Application\\msedge.exe",
        "C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe"
      ]
    : process.platform === "darwin"
      ? ["/Applications/Google Chrome.app/Contents/MacOS/Google Chrome", "/Applications/Microsoft Edge.app/Contents/MacOS/Microsoft Edge"]
      : ["google-chrome", "chromium", "microsoft-edge"];

  const exe = candidates.find((c) => c.includes(path.sep) ? fs.existsSync(c) : false);
  if (exe) {
    const child = spawn(exe, [`--app=${url}`, "--window-size=1220,820"], { detached: true, stdio: "ignore" });
    child.unref();
    return;
  }
  if (process.platform === "win32") spawn("cmd", ["/c", "start", "", url], { detached: true, stdio: "ignore" }).unref();
  else if (process.platform === "darwin") spawn("open", [url], { detached: true, stdio: "ignore" }).unref();
  else spawn("xdg-open", [url], { detached: true, stdio: "ignore" }).unref();
}

const isSelfTest = process.argv.includes("--self-test");
const server = createServer();
server.listen(isSelfTest ? 0 : DEFAULT_PORT, "127.0.0.1", async () => {
  const addr = server.address();
  const port = typeof addr === "object" && addr ? addr.port : DEFAULT_PORT;
  const base = `http://127.0.0.1:${port}/`;
  console.log(`DotMelo Desktop Server listening on ${base}`);
  if (isSelfTest) {
    try {
      const pingRes = await fetch(`${base}api/ping`);
      const pingJson = await pingRes.json();
      const htmlRes = await fetch(base);
      const htmlText = await htmlRes.text();
      const jsRes = await fetch(`${base}app.js`);
      const cssRes = await fetch(`${base}styles.css`);
      if (!pingJson.ok || !pingJson.version || !htmlText.includes("DotMelo") || !jsRes.ok || !cssRes.ok) {
        throw new Error("Self-test check failed");
      }
      console.log("DOTMELO_NODE_SELF_TEST_OK", JSON.stringify(pingJson));
      server.close(() => process.exit(0));
    } catch (e) {
      console.error("DOTMELO_NODE_SELF_TEST_FAILED", e);
      server.close(() => process.exit(1));
    }
  } else if (!process.argv.includes("--no-open")) {
    launchDesktopWindow(base);
  }
});
