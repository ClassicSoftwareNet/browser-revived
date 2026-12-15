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
  - Zero custom `JavascriptInterface` bridges exposed to websites; `X-Requested-With` stripped
- **Dedicated Password Manager:** End-to-end encrypted (**AES-256-GCM**) password vault with autofill, optional custom master passphrase, and recovery key.
- **Optional Cloud Account & Sync (13+):** Sync bookmarks, history, settings, encrypted passwords, and a custom profile picture across devices using Supabase + Cloudflare Workers/D1 (or export/import bookmarks offline in HTML/JSON).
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

## Self-Hosting Cloud Sync
The `cloud-backend/` folder contains the complete Supabase SQL setup (`supabase_setup.sql`), Cloudflare D1 schema (`d1_schema.sql`), and Cloudflare Worker (`worker-dashboard.js` / `worker.js`). Update `app/src/main/java/com/android/browser/cloud/CloudConfig.java` with your own endpoints to self-host.

## License & Credits
Licensed under the **Apache License, Version 2.0** (see [LICENSE](LICENSE)).
Based on the Android Open Source Project (AOSP Browser, KitKat 4.4.4).
