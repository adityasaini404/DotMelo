<div align="center">

# ● DotMelo

**Ad-Free Open-Source Music, HD Music Video Reels & Dot-Matrix Audio Studio for Android**

[![Version](https://img.shields.io/badge/Version-v1.0.0-D71921?style=for-the-badge)](https://github.com/adityasaini404/DotMelo/releases/latest)
[![Android](https://img.shields.io/badge/Android-6.0%2B_(SDK_23--37)-0A0A0C?style=for-the-badge&logo=android&logoColor=white)](https://github.com/adityasaini404/DotMelo/releases/latest)
[![License](https://img.shields.io/badge/License-GPL--3.0-111827?style=for-the-badge)](LICENSE)
[![Open Source](https://img.shields.io/badge/100%25-FOSS%20%26%20Ad--Free-10B981?style=for-the-badge)](README.md)

**[Official Website](https://adityasaini404.github.io/DotMelo/) · [Download Latest APK](https://github.com/adityasaini404/DotMelo/releases/latest) · [Report a Bug](https://github.com/adityasaini404/DotMelo/issues) · [Request Feature](https://github.com/adityasaini404/DotMelo/issues)**

</div>

---

## Overview

**DotMelo** (`com.dotwave.music`) is a free, open-source, zero-tracker Android music & music-video player fusing **Nothing OS dot-matrix minimalism** with **Material 3 Expressive** dynamics and multi-platform catalog discovery.

Stream 320 kbps audio, switch seamlessly into **Full HD Music Video Reels** or **Fullscreen Landscape HD Video**, customize your entire studio theme & launcher icon, explore **Song DNA** backstories, and tune your sound in **Audio Lab 2.0** — completely ad-free.

---

## Key Features

### Streaming, Video & Discovery
- **Multi-Source Music Engine**: Unified search & discovery across YouTube Music / InnerTube, JioSaavn (320 kbps AAC), Apple Music RSS Charts, Spotify Editorial Playlists, Audius Indie, and Local Device Audio (`MP3 / M4A / FLAC`).
- **Short Reels (`MusicFlow`) & Fullscreen HD Video**:
  - Vertical swipeable Music Reels with crisp **Full Frame** / **Crop** toggle, bitrate lock (`1080p / 720p HD`), and real-time audio timestamp sync.
  - On-device **BotGuard WebView & HLS fallback** extractor so music videos play reliably even when raw mobile carrier IPs encounter `LOGIN_REQUIRED`.
  - Smooth handoff into **Fullscreen Landscape Video** (`MusicVideoActivity`) with PiP support, brightness/volume swipe gestures, and baked letterbox auto-crop.
- **Language-Strict Auto-Radio**: Pick your preferred languages on launch (Hindi, English, Punjabi, Tamil, Telugu, Bhojpuri, Marathi, Bengali); tapping a song from Search plays that track and auto-syncs similar artist & language-matched tracks into the queue.
- **Dedicated Artist Profiles (`ArtistProfileActivity`)**: Verified hero banners, follower stats, expandable Wikipedia + catalog bio, **Play All / Shuffle / Radio Mix**, Popular Tracks, Albums & Singles, Featured Playlists, and Similar Artists.

### Audio Lab 2.0 & Smart Playback
- **Real-Time Media3 DSP**: Built-in PCM16 **8D Spatial Stereo Stage Widener** (`StereoWidenerAudioProcessor`), 5-band hardware Equalizer presets (`Studio Flat`, `Deep Bass`, `Spatial HD`, `Vocal Clear`, `EDM Club`, `Late Night`), Sub-Bass Boost, Loudness Enhancer, and Vibe Presets (**Normal**, **Slowed + Chill**, **Nightcore**, **Crisp 1.05x**).
- **SponsorBlock Auto-Skip**: Automatically skips community-tagged non-music intros, outros, and off-topic talking segments on YouTube-sourced tracks.
- **Crossfade & Animated Sleep Timer**: Smooth crossfade transitions (`0s–8s`) and a live dot-matrix countdown ring sleep timer.
- **Offline Music Vault**: Background audio downloads with Wi-Fi-only guard, folder scan for local MP3/FLAC files, and local playlist manager (including **Save Queue as Playlist**).

### Lyrics, Song DNA & Stats
- **5-Provider Synchronized Lyrics**: Fetches timestamped & rich lyrics from **LRCLIB**, **SimpMusic Lyrics**, **BetterLyrics (TTML)**, **YouLyPlus**, and **JioSaavn** with multi-style display (`Typewriter Mono`, `Apple Float`, `Karaoke Fill`, etc.) and distraction-free full-screen lyrics mode.
- **Song DNA**: Instant "Behind the Song" stories and artist biographies powered by the Wikipedia REST API & catalog metadata.
- **On-Device Listening Stats**: Tracks plays, total listening time, top artists, and most replayed tracks privately on-device.

### Customization & Aesthetics
- **6 Home UI Layouts**: Nothing OS, Apple Music, Spotify, JioSaavn, YouTube Music, and Material You styles.
- **Nothing Dark / Light + Custom Theme Studio**: Live dark/light switching, color accent swatches, custom background/accent theme creator, 8 animated bottom navigation styles, and **6 Vivid Color App Icons** (`Nothing Dark`, `Crimson Red`, `Nothing Light`, `Sapphire Blue`, `Neon Emerald`, `Royal Violet`).

---

## Download & Installation

### Pre-built APK
Download the latest universal Android APK directly from **[GitHub Releases](https://github.com/adityasaini404/DotMelo/releases/latest)** or via the **[Official Website](https://adityasaini404.github.io/DotMelo/)**.

### Build from Source

1. **Clone the repository**
   ```bash
   git clone https://github.com/adityasaini404/DotMelo.git
   cd DotMelo
   ```
2. **Configure Android SDK**
   ```bash
   cp local.properties.template local.properties
   # Edit local.properties and set sdk.dir=/path/to/your/android/sdk
   ```
3. **Build APK**
   ```bash
   ./gradlew :app:assembleDebug
   ```
   Output APK: `app/build/outputs/apk/debug/app-debug.apk`

> **Release Signing (Optional)**: Set environment variables `KEYSTORE_FILE`, `STORE_PASSWORD`, `KEY_ALIAS`, and `KEY_PASSWORD` before running `./gradlew :app:assembleRelease`. Never commit `.jks`, `.keystore`, or `local.properties` files.

---

## Open-Source Acknowledgements

DotMelo builds cleanly with inspiration from great open-source projects:
- **[Echo Music](https://github.com/EchoMusicApp/Echo-Music)** — Song DNA, BetterLyrics/SimpMusic/YouLyPlus integrations, Media3 Stereo Widener DSP, and SponsorBlock architecture inspiration
- **[NewPipeExtractor](https://github.com/TeamNewPipe/NewPipeExtractor)** — YouTube stream metadata & extractor toolkit
- **[AndroidX Media3](https://github.com/androidx/media)** — ExoPlayer, HLS/DASH, and PCM audio pipeline
- **[LRCLIB](https://lrclib.net/)**, **[Better Lyrics](https://better-lyrics.boidu.dev/)**, & **[SponsorBlock](https://sponsor.ajay.app/)**

---

## Legal Disclaimer & License

- DotMelo is 100% free, open-source software licensed under the **[GNU General Public License v3.0](LICENSE)** with **no ads, trackers, or monetization**.
- DotMelo does not host or distribute copyrighted media files; it acts strictly as a client accessing publicly available streams and metadata. Users are responsible for complying with local laws and platform Terms of Service.
