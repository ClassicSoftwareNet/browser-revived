# Privacy Policy — Browser Revived

**Effective Date:** December 2026

Browser Revived is designed to be private by default. You can use the browser completely offline without creating an account.

## 1. Local Browsing Data
By default, all browsing data—including your bookmarks, browsing history, cookies, downloaded files, and settings—is stored **only on your device**.
- **Incognito tabs** are never saved to browsing history, never trigger password saving, and are excluded from ad-blocker statistics and start-page icon caching.

## 2. Optional Cloud Accounts & Sync (13+ Only)
Creating an account is completely optional and available only to users **13 years of age or older**. If you choose to create an account, we store:
- **Account info (Supabase Auth):** Email address, chosen display name (nickname), and birth date (used solely to verify 13+ eligibility).
- **Profile picture (Supabase Storage, optional):** If you upload a profile picture, it is resized on your device (256×256 px) and stored until you remove it or delete your account.
- **Synced browser data (Cloudflare D1):** Sync categories default to **OFF** until you explicitly choose which categories to enable during sign-in or in **Settings → Account & sync**. Bookmarks, history, and settings are stored **in plaintext** in Cloudflare D1; only saved passwords are encrypted on-device before upload.

## 3. Encrypted Passwords
Saved website passwords are encrypted **on your device** using AES-256-GCM before being synced:
- **Default mode (convenience):** The vault key is wrapped using a key derived from your account password (PBKDF2-HMAC-SHA256, 150,000 iterations) so your passwords unlock automatically when you sign in on another device. Because your account password is sent to Supabase Auth at sign-in, this default mode is **not** strictly zero-knowledge.
- **Custom Master Passphrase mode (true zero-knowledge E2EE):** You can set an optional **Custom Master Passphrase** in **Settings → Passwords**. That passphrase never leaves your device, ensuring neither Browser Revived nor its backend servers can decrypt your synced vault.

## 4. Offline Page Translation
Page translation uses **Google ML Kit Translate** on-device. Webpage text is translated locally on your phone or tablet and is never sent to our servers. When you choose a new language for the first time, the offline language pack (~30 MB) is downloaded directly from Google. You can view or delete downloaded language packs anytime in **Settings → General → Offline translation languages**.

## 5. Opt-In Crash Reports
Crash reporting is **disabled by default** unless you opt in during first-run setup or in **Settings → Privacy & security**. When enabled, crash reports are sent through a rate-limited Cloudflare Worker and forwarded to a private **Discord** channel for debugging (nothing is stored in a database). Reports contain only:
- App version, Android version, and device model
- The Java/Android stack trace with **exception messages redacted** (only exception class names and stack frames are sent)

Crash reports never include exception detail text, visited URLs, cookies, browsing history, account credentials, or saved passwords.

## 6. Third-Party Websites & Services
When you visit websites, download ad-blocker filter lists, or use search engines (such as Google, DuckDuckGo, Bing, or Wikipedia), your requests go directly to those third-party services under their own privacy policies.

## 7. Data Export & Permanent Deletion
- You can export your bookmarks offline (HTML or JSON) anytime in **Settings → Account & sync**.
- You can permanently delete your account, profile picture, and all synced cloud data at any time in **Settings → Account & sync → Delete account**. Deletion is immediate and irreversible.
