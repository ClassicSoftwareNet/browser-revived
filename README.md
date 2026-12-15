# Browser Revived

A fast, lightweight, modern revival of the classic **Android 4.4.4 KitKat AOSP Browser**, updated for modern Android (**Android 6.0+ / API 23–34**, 64-bit & 32-bit ARM).

## Features
- **Classic KitKat Holo UI:** Authentic phone & tablet layouts, Dark / Light / System themes, and custom toolbar colors.
- **Built-in Ad & Tracker Blocker:** Supports cosmetic CSS hiding, third-party rules, exception rules, tracking-parameter stripping, per-site pause, daily/weekly stats, and selectable lists (Built-in, AdGuard Mobile, EasyList, Peter Lowe, StevenBlack, custom URL, or local file).
- **Offline Page Translation:** 100% on-device translation powered by **Google ML Kit Translate + Language ID** (59 languages, viewport-first, dynamic DOM observer, per-tab auto-translate, offline pack manager).
- **Privacy & Security:**
  - HTTPS-Only mode (enabled by default)
  - Incognito mode isolated from history, password saving, and ad-blocker stats
  - Native **Cookie Viewer & Editor** (including `HttpOnly` cookies)
  - On-demand Camera, Microphone, and Location site permissions
  - No `JavascriptInterface` bridges exposed to external websites (one local-only `StartPageBridge` is attached strictly on `browser:home` and removed before navigating to any other page; pull-to-refresh and password autofill use private `WebMessagePort` channels); `X-Requested-With` stripped
- **Dedicated Password Manager:** Client-side **AES-256-GCM** encrypted password vault with autofill and recovery key. By default, the vault key is wrapped with your account password for automatic cross-device unlock; enable an optional **Custom Master Passphrase** in *Settings → Passwords* for true zero-knowledge end-to-end encryption (where the passphrase never leaves your device).
- **Optional Cloud Account & Sync (13+):** Sync categories default to **OFF**; after signing in you choose which categories to enable (bookmarks, history, settings, and/or encrypted passwords). Bookmarks, history, and settings are stored in plaintext in Cloudflare D1; passwords are encrypted on-device before upload. You can also export/import bookmarks offline in HTML/JSON without an account.
- **Modern Browsing Essentials:** Reader Mode, Custom User-Agent picker, Drag-to-reorder tabs, Pull-to-Refresh with game/canvas guard, QR code URL sharing, Ultra-Clean offline Start Page (`browser:home`), HTML test page (`browser:demo`), and bandwidth controls for search suggestions and background tab loading.

## Privacy Policy
Read the full Privacy Policy here:
https://classicsoftwarenet.github.io/browser-revived-privacy/

## Building from Source
1. Clone this repository.
2. Make sure you have **JDK 17** and **Android SDK (API 34)** installed.
3. Build a debug APK:
   ```bash
   ./gradlew :app:assembleDebug
   ```
4. To build a signed release APK, create a gitignored `keystore.properties` file in the project root (or set `BR_KEYSTORE_PROPS` to its path) with:
   ```properties
   storeFile=/path/to/your-keystore.jks
   storePassword=YOUR_STORE_PASSWORD
   keyAlias=YOUR_KEY_ALIAS
   keyPassword=YOUR_KEY_PASSWORD
   ```
   Then run:
   ```bash
   ./gradlew :app:assembleRelease
   ```

## Self-Hosting Cloud Sync & Crash Reporting
The `cloud-backend/` folder contains the complete backend source code for transparency and self-hosting:
- `supabase_setup.sql` — 13+ sign-up Auth Hook and `avatars` Storage bucket RLS rules
- `d1_schema.sql` — Cloudflare D1 SQL schema
- `worker-dashboard.js` / `worker.js` — Cloudflare Sync Worker (JWT JWKS verification + rate limiting)
- `crashlog-worker.js` — Cloudflare Crash-Log Worker (rate-limited, forwards opt-in sanitized stack traces to Discord and stores nothing)

Update `app/src/main/java/com/android/browser/cloud/CloudConfig.java` with your own endpoints to self-host.

## License & Credits
Licensed under the **Apache License, Version 2.0** (see [LICENSE](LICENSE)).
Based on the Android Open Source Project (AOSP Browser, KitKat 4.4.4).
