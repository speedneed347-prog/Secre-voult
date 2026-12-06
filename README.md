# PhotoVault — Intelligent Multi-Drive & Google Photos Manager

PhotoVault is a native Android application built with Kotlin, Jetpack Compose, Material 3, Room, WorkManager, and Google Identity Services (`AuthorizationClient`). It intelligently distributes photos and videos across unlimited connected Google Drive and Google Photos accounts while enforcing a strict **Single Destination Policy** backed by streaming **SHA-256 duplicate prevention** and **automatic failover**.

## Key Capabilities

- **Unlimited Multi-Account Cloud Management**: Connect multiple Google Drive and Google Photos accounts independently using Google's original OAuth architecture (`AuthorizationClient`) with minimum required scopes (`drive.file`, `photoslibrary.appendonly`, and `photospicker.mediaitems.readonly`).
- **Intelligent Distribution Engine**: Pre-filters ineligible destinations (disabled, reauthorization required, revoked, full storage, unsupported format, or failover-excluded), then ranks eligible accounts using a configurable weighted scoring model:
  - **Storage suitability**: 50% (real Drive API quota where exposed; honest neutral baseline for Google Photos without fabricating unknown capacity)
  - **Upload reliability**: 25%
  - **Connection health**: 15%
  - **User priority**: 10%
  - Supports automatic distribution, provider preference (`Auto` / `Google Drive` / `Google Photos`), per-account priority (1–10), and manual per-file destination override.
- **Single Destination Policy & SHA-256 Duplicate Prevention**: Every original file is hashed via safe 64KB streaming reads and checked against PhotoVault's Room database (`UNIQUE` index on `cloud_files.sha256Hash`) and remote `appProperties` before uploading. Duplicate backups are never silently created.
- **Google Drive API v3 & Google Photos API**:
  - Drive: storage quota monitoring, `PhotoVault` folder creation, chunked 2MB resumable uploads with HTTP `308` offset recovery, remote verification, safe downloads to `Downloads/PhotoVault`, and confirmed cloud deletion.
  - Photos: supported `photoslibrary.appendonly` two-step upload (`POST /v1/uploads` -> `POST /v1/mediaItems:batchCreate` with RPC verification) and official Google Photos Picker API (`photospicker.googleapis.com/v1/sessions`).
- **Automatic Failover & WorkManager Queue**: Classifies storage-full, network, auth-expired, auth-revoked, quota/rate-limit, server, and unsupported-format errors; resumes interrupted uploads; fails over transparently to the next eligible account; supports pause, resume, cancel, retry, Wi-Fi/battery/charging constraints, foreground progress notifications, and restart recovery.
- **Google Photos-Inspired UI (English & Bengali)**: Four adaptive navigation destinations (**Photos**, **Collections**, **Backup**, **Profile**), date-grouped rounded grid, pinch-to-zoom viewer, multi-select, albums, search, light/dark themes, and instant English / বাংলা switching.
- **Security by Design**: No custom backend, no ads, no third-party analytics, Android Keystore AES-256-GCM encrypted token vault (zero raw OAuth tokens in Room), HTTPS-only transport enforcement, token-redacting logs, zero broad storage permissions (uses Android Photo Picker), and local originals are never deleted automatically.

## Build & Test

```bash
# Run unit, Robolectric, MockWebServer, Room migration, and WorkManager tests
gradle :app:testDebugUnitTest

# Build debug APK
gradle :app:assembleDebug
```

## Google Cloud Setup

Before authorizing live Google accounts on a physical device or emulator, complete the Google Cloud OAuth configuration documented in [GOOGLE_CLOUD_SETUP.md](GOOGLE_CLOUD_SETUP.md).
