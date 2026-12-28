<div align="center">

# dl<span style="color:#38bdf8">.</span>

**A minimal, tactile, offline-first media downloader for Android.**

[![Latest Release](https://img.shields.io/github/v/release/Durgasankardas/dl-android?style=flat-square&color=0284c7&label=release)](https://github.com/Durgasankardas/dl-android/releases/latest)
[![Build APK](https://img.shields.io/github/actions/workflow/status/Durgasankardas/dl-android/build-apk.yml?style=flat-square&label=build)](https://github.com/Durgasankardas/dl-android/actions)
[![Platform](https://img.shields.io/badge/platform-Android%207.0%2B%20(arm64)-181b20?style=flat-square)](#installation)
[![Engine](https://img.shields.io/badge/engine-yt--dlp%20%2B%20FFmpeg%20%2B%20Aria2c-181b20?style=flat-square)](#architecture)

<br />

[**Download Latest APK →**](https://github.com/Durgasankardas/dl-android/releases/latest)

</div>

---

## Overview

**dl.** wraps `yt-dlp`, `FFmpeg`, `Aria2c`, and a native `QuickJS-NG` runtime inside a lightweight Kotlin + WebView Android app. Everything runs locally on your device—no external APIs, no tracking, and no bloated interface.

## Key Features

* **High-Resolution Video & Audio** — Download MP4 up to **4K (2160p) / 2K / 1080p** with stream-copy muxing (no unnecessary re-encoding), or extract **MP3** at **320 / 192 / 128 kbps**.
* **Turbo Multi-Connection Engine** — Uses bundled `Aria2c` (`-x 8 -s 8`) for faster downloads, with automatic fallback to standard `yt-dlp` when a host restricts multi-stream connections.
* **Bundled QuickJS-NG Runtime** — Cross-compiled `libqjs.so` solves YouTube EJS challenges locally so full HD/4K and audio-only formats stay unlocked.
* **Non-Blocking Background Queue** — Start a download and immediately paste your next link. Active progress, live speed, and queued jobs stay accessible in a collapsible top strip.
* **One-by-One Playlist Support** — Automatically detects playlist URLs (with a single-video/full-playlist switch when applicable) and downloads items sequentially into dedicated folders.
* **In-App Categorized Library & Player** — Browse downloads separated into **Videos**, **Audio**, and **Playlists** with live counts. Play MP3s in a docked mini-player and MP4s in a built-in native video overlay (or open externally).
* **Native Share-to-Download** — Share any link directly from YouTube, Instagram, X, or Reddit to **dl.** via Android's share sheet.
* **In-App YouTube Sign-In & Engine Updater** — 1-tap local cookie export to bypass mobile CGNAT bot checks, plus 1-tap `yt-dlp` Nightly updates without reinstalling the APK.
* **Tactile Light & Dark Themes** — Staged reveal controls, instant previews, and adaptive system status/navigation bars.

---

## Installation

1. Open the [**Releases**](https://github.com/Durgasankardas/dl-android/releases/latest) page.
2. Download the latest versioned APK (e.g., `dl.v1.1.apk`).
3. Install it on any `arm64-v8a` Android device (Android 7.0 / API 24 or higher).

### First-Launch Tips
* **Update Engine (`↻`)** — Tap the refresh icon in the top bar if a site changes its extractor to pull the latest `yt-dlp` nightly build directly inside the app.
* **YouTube Sign-In (Key Icon)** — If YouTube triggers a bot check on mobile data, tap the key icon, sign in, and tap **Save**. Cookies stay strictly on your device in private app storage.

---

## Storage Layout

Files are saved directly to Android's public `Downloads` directory so they remain accessible across your Gallery and File Manager:

```text
Downloads/
└── dl/
    ├── Videos/        # Standalone MP4 downloads
    ├── Audio/         # Standalone MP3 downloads
    └── Playlists/
        └── <Title>/   # Sequential playlist downloads
