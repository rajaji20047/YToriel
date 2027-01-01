# Privacy

ClearStream is a hardened fork based on [Oriel by khush2003](https://github.com/khush2003/oriel).
It has no server, no telemetry, no auto-updater, and no account of its own.

## Removed from upstream

- **Analytics / telemetry removed:** Aptabase code, `APTABASE_KEY` build config, first-launch prompt, and toggle have been completely deleted.
- **In-app updater removed:** automatic GitHub API update checks (`api.github.com`), APK downloads, `UpdateReceiver`, and the `REQUEST_INSTALL_PACKAGES` permission have been completely deleted.
- **Issue submission links removed:** diagnostic notes stay strictly on-device unless you manually copy or share them through Android's share sheet.

## Stored on your phone

- Watch history, search history, resume positions, likes, saved and local playlists, followed
  channels, notifications rules, and settings stay in private app storage and are excluded from
  Android backups and device-to-device transfers.
- If you sign in: your YouTube session cookie is encrypted with AES-256-GCM using a key kept in the
  Android Keystore (`clearstream.account.cookie`). It is never logged, and `CredentialGuard` strips
  credential headers on any request not going over HTTPS (port 443, no userinfo) to YouTube/Google.
- Re-authenticating a profile whose `DATASYNC_ID` is missing or does not match clears its cached
  pages on disk so feeds from a prior account cannot leak across accounts (Issue #73).
- Local diagnostics (up to 5 crashes and 40 recent errors) are scrubbed of URL queries, cookies,
  auth headers, emails, IPs, and long tokens before being saved.

## Network connections

- **YouTube / Google (required):** `youtube.com`, `googlevideo.com`, `ytimg.com`, `ggpht.com`,
  `googleusercontent.com`, and `accounts.google.com` when signing in. Works signed out.
- **Optional community services (OFF by default, isolated HTTP client):**
  - **SponsorBlock** (`sponsor.ajay.app`): off until enabled in Settings › Skipping. Sends only the
    first 4 characters of a SHA-256 hash prefix of the video ID.
  - **Return YouTube Dislike** (`returnyoutubedislikeapi.com`): off until enabled in Settings › Skipping.
    Sends the video ID to fetch dislike counts.
  - Both use a separate OkHttp client/dispatcher/connection pool from YouTube requests.

No requests are ever made automatically to `khush2003`, Aptabase, or GitHub.
