# Privacy Policy — Just Listen

Just Listen is designed to be **local-first** and privacy-respecting. You can listen to music without creating an account, and any cloud features are strictly opt-in through your Audius account.

## 1. Local-First Guest Mode (No Account Required)
When you use Just Listen without signing in:
- **Stored only on your device:** Listening history, playback insights, local favorites, locally created playlists, equalizer and crossfade settings, theme preferences, blocked users, and hidden comments are stored in your device's local SQLite database.
- **Public API requests:** Discovering trending tracks, playlists, artist profiles, search results, and optional Unsplash playlist cover presets sends read-only API requests to Audius discovery/content nodes (`api.audius.co` and healthy Audius discovery/creator nodes). No personal account credentials are sent in guest mode.

## 2. Optional Audius Account Sign-In (OAuth 2.0 + PKCE)
Signing in with an Audius account is completely optional:
- **Secure Authentication:** Sign-in uses OAuth 2.0 with PKCE (SHA-256) and CSRF `state` verification directly with Audius (`audius.co`). Just Listen never sees or stores your Audius password.
- **Encrypted Credential Storage:** OAuth access tokens, refresh tokens, and cached session identifiers are stored strictly on your device using platform-backed secure storage:
  - **Android:** AES-256-GCM encryption backed by the Android Keystore.
  - **iOS:** Apple Keychain protected with `kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly` (tokens stay on your device and are not transferred across devices via backups).
- **Cloud Sync & Social Interactions:** When signed in, your authorized Audius session is used to communicate directly with the Audius API to sync and perform actions you initiate:
  - Favorites and playlists (including an offline retry queue stored locally until synced)
  - Comments and comment reactions
  - Artist follows, reposts, feed, and follow notifications
  - Creator dashboard statistics (listen counts, downloads, and sales aggregates)
- **On-Device Profile Overrides:** Custom local profile display preferences remain stored locally on your device.

## 3. On-Device Media & Offline Cache
- Audio streams and downloaded offline tracks are cached locally on your device for smooth playback and offline listening, using platform-encrypted storage protections where enabled.
- Cached media and offline downloads never leave your device and can be removed at any time from app storage or by uninstalling the app.

## 4. No Tracking, Ads, or Third-Party Data Selling
- Just Listen does not sell, rent, or trade your personal data.
- Just Listen does not include third-party advertising networks or behavioral analytics trackers.
- Network logging is disabled in release builds and sensitive headers/tokens are redacted in debug builds.

## 5. Your Data Controls
- **Sign Out:** Signing out immediately clears stored OAuth tokens from your device's Keystore/Keychain and returns the app to local-first guest mode.
- **Clear Local Data:** You can clear cached media, local playlists, listening history, and settings by clearing app data or uninstalling Just Listen.
- **Cloud Account Data:** Because cloud favorites, playlists, comments, follows, and reposts live on the Audius network, you can manage or delete your Audius account data directly through Audius according to the [Audius Privacy Policy](https://audius.co/legal/privacy-policy).

