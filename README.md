<p align="center">
  <img src="assets/feature-graphic.png" alt="Podde — Minimalist Offline-First FOSS Podcast Player" width="100%" />
</p>

<h1 align="center">Podde</h1>

<p align="center">
  <strong>A minimalist, offline-first, 100% FOSS Android podcast player — built with Material 3 Expressive &amp; Jetpack Media3.</strong>
</p>

<p align="center">
  <img src="https://img.shields.io/badge/Status-Alpha-orange.svg" alt="Status: Alpha" />
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-GPLv3-blue.svg" alt="License: GPL v3" /></a>
  <img src="https://img.shields.io/badge/100%25-FOSS-2ea44f.svg" alt="100% FOSS" />
  <img src="https://img.shields.io/badge/Android-8.0%2B-3DDC84.svg?logo=android&logoColor=white" alt="Android 8.0+" />
  <a href="https://github.com/fraggelabs/podde/releases"><img src="https://img.shields.io/github/v/release/fraggelabs/podde?label=Release" alt="Latest Release" /></a>
</p>

> [!WARNING]
> **Early Alpha — Not Ready for Daily Use**
>
> Podde is currently in early **alpha** and under active development. Features, UI, database schemas, and sync behavior may change without notice, and bugs or breaking changes are expected. Please do not rely on it as your primary podcast player yet.

<p align="center">
  <a href="https://apps.obtainium.imranr.dev/redirect?r=obtainium://app/%7B%22id%22%3A%22com.fraggelabs.podde%22%2C%22url%22%3A%22https%3A%2F%2Fgithub.com%2Ffraggelabs%2Fpodde%22%2C%22author%22%3A%22fraggelabs%22%2C%22name%22%3A%22Podde%22%7D"><img src="assets/badges/install-obtainium.svg" alt="Install with Obtainium" width="228" /></a>
  <a href="https://github.com/fraggelabs/podde/releases/latest"><img src="assets/badges/download-apk.svg" alt="Download APK from GitHub Releases" width="228" /></a>
</p>

---

**Podde** is a quiet, cozy listening pod for your podcasts. No accounts, no ads, no tracking, no social feeds, and no algorithmic clutter — just your subscriptions, smart playlists, automatic offline downloads, and a tactile **Material 3 Expressive** interface.

## Screenshots

<p align="center">
  <img src="assets/screenshots/listen.png" alt="Listen — Smart Playlists & Mini-Player" width="23%" />
  &nbsp;
  <img src="assets/screenshots/now-playing.png" alt="Now Playing — Wavy Seek Bar & Artwork Tint" width="23%" />
  &nbsp;
  <img src="assets/screenshots/podcasts.png" alt="Podcasts Grid" width="23%" />
  &nbsp;
  <img src="assets/screenshots/settings.png" alt="Settings — Dynamic Color & Custom Palettes" width="23%" />
</p>

## Features

- **Smart Playlists (Dynamic Filters):**
  - **New Releases** & **In Progress** update automatically via reactive Room `Flow` queries (strictly mutually exclusive with a 5-second accidental-tap threshold and configurable timeframe).
  - **Up Next Queue** with haptic drag-to-reorder, swipe-to-remove with Undo, speed-adjusted total remaining duration, and live synchronization with Media3 playback.
- **Rock-Solid Playback & Gentle Sleep Timer:**
  - Powered by **Jetpack Media3** (`ExoPlayer`, `MediaLibraryService`, `MediaSession`) for reliable background playback, lock-screen & notification controls, audio focus, and auto-pause on headphone disconnect.
  - Persistent **Mini-Player** expanding into full-screen **Now Playing** with an animated **Wavy Seek Bar**, subtle artwork-tinted wash, variable speed (`0.5x–3.0x`), and sanitized **Show Notes** with clickable links & seekable timestamps.
  - **Sleep Timer** (`15 / 30 / 45 / 60 min`, *End of current episode*, `+5 min` extension) with a smooth **10-second fade-out** before pausing.
- **Smart Offline Downloads & Automatic Cleanup:**
  - Background RSS syncing (`ETag` / `If-Modified-Since` conditional GET) chained into resumable HTTP `Range` downloads via **WorkManager** (with Wi-Fi-only and battery constraints).
  - **Back-catalog protection:** Never floods storage on subscribe (configurable `None` or `Latest 1` on manual subscribe; always `0` on bulk OPML import).
  - **Auto-delete** completed episodes (immediately or after 24h) and **Keep latest N per show** (`1 / 3 / 5 / 10 / All`, default `5`).
- **Material 3 Expressive Theming & Localization:**
  - System / Light / Dark modes, Android 12+ **Dynamic Color (Material You)**, and 5 custom tonal seed palettes (*Ocean*, *Forest*, *Terracotta*, *Violet*, *Monochrome*).
  - Full **English & Swedish** localization with live in-app language switching.
- **Easy Migration & Bulk Backlog Tools:**
  - Search podcasts via the public iTunes Search API (tap any result to preview description & recent episodes before subscribing), paste any RSS/Atom URL directly, or **Import / Export OPML** from Settings.
  - One-tap **Mark all as played** (per show, older than an episode, or globally) to cleanly clear old backlogs when switching apps.
- **Optional Self-Hosted Sync & Web App (`podde-server`):**
  - 100% opt-in single-container **Go + SQLite** Docker server (`~20 MB`, port `7633`) with an embedded minimalist **Web App / PWA** to keep subscriptions, listening progress, and Up Next synced across Android devices and desktop browsers.

---

## Download & Install

<p align="center">
  <a href="https://apps.obtainium.imranr.dev/redirect?r=obtainium://app/%7B%22id%22%3A%22com.fraggelabs.podde%22%2C%22url%22%3A%22https%3A%2F%2Fgithub.com%2Ffraggelabs%2Fpodde%22%2C%22author%22%3A%22fraggelabs%22%2C%22name%22%3A%22Podde%22%7D"><img src="assets/badges/install-obtainium.svg" alt="Install with Obtainium" width="228" /></a>
  <a href="https://github.com/fraggelabs/podde/releases/latest"><img src="assets/badges/download-apk.svg" alt="Download APK from GitHub Releases" width="228" /></a>
</p>

Podde is designed to be installed and kept up-to-date directly from GitHub Releases using **[Obtainium](https://github.com/ImranR98/Obtainium)**:

1. Tap **Install with Obtainium** above on your Android device (or open Obtainium → **Add App** and enter `https://github.com/fraggelabs/podde`).
2. Obtainium automatically tracks the signed `podde-v*.apk` attached to each GitHub Release and keeps Podde updated.

Prefer a manual install? Tap **Download APK** above to grab the latest signed APK directly from [GitHub Releases](https://github.com/fraggelabs/podde/releases/latest).

---

## Self-Hosted Sync & Web App (Optional Docker Server)

Podde is **100% offline-first by default** and never requires a server. If you want multi-device sync and a matching browser player on your homelab or NAS, run the lightweight **Podde Server** container (pure Go + SQLite, ~20 MB, multi-arch `amd64`/`arm64`):

```yaml
services:
  podde:
    image: ghcr.io/fraggelabs/podde-server:latest
    container_name: podde-server
    restart: unless-stopped
    read_only: true
    security_opt:
      - no-new-privileges:true
    cap_drop:
      - ALL
    tmpfs:
      - /tmp
    pids_limit: 128
    mem_limit: 256m
    ports:
      - "7633:7633"
    environment:
      - PODDE_PORT=7633
      # Leave empty on first start to auto-generate a key in /data/api-key.txt (mode 0600).
      # Retrieve it via: docker exec podde-server /usr/local/bin/podde-server -print-key
      - PODDE_API_KEY=your-secret-api-key
      - PODDE_SYNC_INTERVAL=30m
      # Set to true only when running behind a trusted HTTPS reverse proxy (Caddy/Traefik/Nginx)
      - PODDE_TRUST_PROXY=false
    volumes:
      - podde_data:/data

volumes:
  podde_data:
```

> **Note on volume permissions:** The hardened distroless image runs as non-root UID/GID `65532`. Fresh Docker named volumes work out of the box. If you use a host bind mount or upgrade from an older UID `1000` volume, either run `chown -R 65532:65532 <data-dir>` or set `user: "1000:1000"` in `docker-compose.yml`.

1. Start the server (`docker compose up -d`) and open `http://<your-server>:7633` in any browser to use the built-in Web App (English & Swedish).
2. In Podde on Android, open **Settings → Self-Hosted Sync**, toggle **Sync with Podde Server**, enter your server URL (`http://192.168.x.x:7633` or your HTTPS reverse-proxy URL) and `PODDE_API_KEY`, then tap **Sync Now**.

See [`server/`](server/) for the full Go source, `Dockerfile`, and `docker-compose.yml`.

---

## 100% FOSS & Privacy

Podde is built from the ground up to respect your privacy and freedom:

- **Zero proprietary libraries:** No Google Play Services, no Firebase, no Crashlytics, no analytics, and no ad SDKs.
- **Reproducible FOSS APK:** Google Play's proprietary `dependenciesInfo` signing block is explicitly disabled (`includeInApk = false`, `includeInBundle = false`).
- **Offline-first & local:** All subscriptions, listening progress, queues, and audio files stay strictly on your device.
- **Transparent network access:** Podde only connects to the podcast RSS feeds & audio servers you subscribe to, plus the optional unauthenticated iTunes Search API when you type a search query (never contacted if you add feeds via direct RSS URL or OPML).

---

## Building from Source

### Requirements
- JDK 17+ (or Android Studio's bundled JBR)
- Android SDK (`compileSdk 37.1`, `minSdk 26`)

### Build & Test
```bash
# Run unit & in-memory Room database tests
./gradlew testDebugUnitTest

# Assemble debug APK
./gradlew assembleDebug
```

### Signed Release Builds (for Obtainium / GitHub Releases)
Set the following environment variables (or GitHub Actions repository secrets) to produce consistently signed release APKs:
- `PODDE_KEYSTORE_BASE64` (GitHub Actions secret) / `PODDE_KEYSTORE_PATH` (local file path)
- `PODDE_KEYSTORE_PASSWORD`
- `PODDE_KEY_ALIAS`
- `PODDE_KEY_PASSWORD`

Tagging a commit (`git tag v0.1.0 && git push origin v0.1.0`) automatically runs tests, builds the release APK, and publishes a GitHub Release ready for Obtainium.

---

## License

Podde is free and open-source software licensed under the **GNU General Public License v3.0** — see [LICENSE](LICENSE) for details.
