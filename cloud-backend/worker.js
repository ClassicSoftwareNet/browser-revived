// ============================================================================
// Browser Revived — Cloudflare Sync Worker (Wrangler + jose version)
// Deploy with: npm install && npx wrangler deploy
//
// Required Worker Environment Variables / Secrets:
//   - DB                        (D1 database binding)
//   - SUPABASE_URL              (Var: https://<project-ref>.supabase.co)
//   - SUPABASE_ANON_KEY         (Var: your Supabase anon/publishable key)
//   - SUPABASE_SERVICE_ROLE_KEY (SECRET ONLY: never put in the Android APK!)
// ============================================================================

import { createRemoteJWKSet, jwtVerify } from "jose";

const MAX_BODY_BYTES = 100 * 1024; // 100 KB
const CAPS = {
  bookmarks: 1000,
  history: 1000,
  passwords: 500,
  devices: 10,
  settingsBytes: 16 * 1024,
  titleChars: 200,
  urlChars: 2048,
};

let cachedJwksUrl = "";
let jwks = null;

function getJwks(supabaseUrl) {
  const url = `${supabaseUrl.replace(/\/+$/, "")}/auth/v1/.well-known/jwks.json`;
  if (!jwks || cachedJwksUrl !== url) {
    cachedJwksUrl = url;
    jwks = createRemoteJWKSet(new URL(url), { cooldownDuration: 30_000 });
  }
  return jwks;
}

function isValidDisplayName(name) {
  if (typeof name !== "string") return false;
  const trimmed = name.trim();
  return (
    trimmed.length >= 1 &&
    trimmed.length <= 30 &&
    /^[A-Za-z _.-]{1,30}$/.test(trimmed) &&
    /[A-Za-z]/.test(trimmed)
  );
}

function isValid13PlusMetadata(meta) {
  if (!meta || typeof meta !== "object") return false;
  const year = Number(meta.birth_year);
  const month = Number(meta.birth_month);
  const day = meta.birth_day !== undefined ? Number(meta.birth_day) : 1;
  if (!Number.isInteger(year) || !Number.isInteger(month) || !Number.isInteger(day)) return false;
  if (year < 1900 || month < 1 || month > 12 || day < 1 || day > 31) return false;
  if (!isValidDisplayName(meta.display_name)) return false;
  const now = new Date();
  const curY = now.getUTCFullYear();
  const curM = now.getUTCMonth() + 1;
  const curD = now.getUTCDate();
  if (year > curY) return false;
  const age = curY - year;
  if (age > 13) return true;
  if (age < 13) return false;
  if (curM > month) return true;
  if (curM < month) return false;
  return curD >= day;
}

async function authenticate(request, env) {
  const auth = request.headers.get("Authorization") || "";
  if (!auth.startsWith("Bearer ")) {
    return new Response("Unauthorized", { status: 401 });
  }
  const token = auth.slice(7).trim();
  const baseUrl = env.SUPABASE_URL.replace(/\/+$/, "");
  try {
    const { payload } = await jwtVerify(token, getJwks(baseUrl), {
      issuer: `${baseUrl}/auth/v1`,
      audience: "authenticated",
    });
    if (!payload.sub) return new Response("Invalid subject", { status: 401 });
    if (!isValid13PlusMetadata(payload.user_metadata)) {
      return new Response("Invalid account metadata", { status: 403 });
    }
    return payload.sub; // Sole trusted user_id
  } catch {
    return new Response("Invalid or expired token", { status: 401 });
  }
}

async function readBoundedJson(request) {
  const buf = await request.arrayBuffer();
  if (buf.byteLength > MAX_BODY_BYTES) return { error: 413 };
  try {
    return { data: JSON.parse(new TextDecoder().decode(buf)) };
  } catch {
    return { error: 400 };
  }
}

function isSyncableUrl(url) {
  return typeof url === "string" && /^https?:\/\//i.test(url);
}

export default {
  async fetch(request, env) {
    const url = new URL(request.url);

    if (request.method === "GET" && url.pathname === "/health") {
      return Response.json({ ok: true });
    }

    const authResult = await authenticate(request, env);
    if (authResult instanceof Response) return authResult;
    const userId = authResult;

    // 1. Delta Pull: GET /sync?since=<epoch_ms>
    if (request.method === "GET" && url.pathname === "/sync") {
      const since = Math.max(0, Math.floor(Number(url.searchParams.get("since") || "0")));
      const [bookmarks, history, passwords, settings] = await env.DB.batch([
        env.DB.prepare(
          "SELECT id, parent_id, title, url, is_folder, deleted, updated_at FROM bookmarks WHERE user_id = ? AND updated_at > ? ORDER BY updated_at ASC LIMIT 1000"
        ).bind(userId, since),
        env.DB.prepare(
          "SELECT url, title, visit_count, deleted, updated_at FROM history WHERE user_id = ? AND updated_at > ? ORDER BY updated_at ASC LIMIT 1000"
        ).bind(userId, since),
        env.DB.prepare(
          "SELECT id, origin, ciphertext, salt, deleted, updated_at FROM passwords WHERE user_id = ? AND updated_at > ? ORDER BY updated_at ASC LIMIT 500"
        ).bind(userId, since),
        env.DB.prepare(
          "SELECT payload, updated_at FROM user_settings WHERE user_id = ? AND updated_at > ?"
        ).bind(userId, since),
      ]);

      return Response.json({
        serverTime: Date.now(),
        bookmarks: bookmarks.results || [],
        history: history.results || [],
        passwords: passwords.results || [],
        settings: (settings.results && settings.results[0]) || null,
      });
    }

    // 2. Batched Push: POST /sync
    if (request.method === "POST" && url.pathname === "/sync") {
      const parsed = await readBoundedJson(request);
      if (parsed.error === 413) return new Response("Payload Too Large", { status: 413 });
      if (parsed.error === 400 || !parsed.data || typeof parsed.data !== "object") {
        return new Response("Invalid JSON", { status: 400 });
      }
      const body = parsed.data;
      const now = Date.now();
      const stmts = [];

      // Bookmarks (capped at 1,000 rows per user)
      if (Array.isArray(body.bookmarks)) {
        for (const b of body.bookmarks.slice(0, 100)) {
          const id = String(b.id || "").trim().slice(0, 64);
          const isFolder = b.is_folder ? 1 : 0;
          const bUrl = isFolder ? "" : String(b.url || "").slice(0, CAPS.urlChars);
          if (!id || (!isFolder && !isSyncableUrl(bUrl))) continue;
          const title = String(b.title || "").slice(0, CAPS.titleChars);
          const parentId = b.parent_id ? String(b.parent_id).slice(0, 64) : null;
          const deleted = b.deleted ? 1 : 0;
          stmts.push(
            env.DB.prepare(
              `INSERT INTO bookmarks (user_id, id, parent_id, title, url, is_folder, deleted, updated_at)
               VALUES (?, ?, ?, ?, ?, ?, ?, ?)
               ON CONFLICT(user_id, id) DO UPDATE SET
                 parent_id = excluded.parent_id,
                 title = excluded.title,
                 url = excluded.url,
                 is_folder = excluded.is_folder,
                 deleted = excluded.deleted,
                 updated_at = excluded.updated_at`
            ).bind(userId, id, parentId, title, bUrl, isFolder, deleted, now)
          );
        }
        stmts.push(
          env.DB.prepare(
            `DELETE FROM bookmarks WHERE user_id = ? AND id NOT IN (
               SELECT id FROM bookmarks WHERE user_id = ? ORDER BY updated_at DESC LIMIT ?
             )`
          ).bind(userId, userId, CAPS.bookmarks)
        );
      }

      // History (deduplicated by (user_id, url), capped at 1,000 rows per user)
      if (Array.isArray(body.history)) {
        for (const h of body.history.slice(0, 100)) {
          const hUrl = String(h.url || "").slice(0, CAPS.urlChars);
          if (!isSyncableUrl(hUrl)) continue;
          const title = String(h.title || "").slice(0, CAPS.titleChars);
          const visits = Math.max(1, Math.min(100000, Math.floor(Number(h.visit_count || 1))));
          const deleted = h.deleted ? 1 : 0;
          stmts.push(
            env.DB.prepare(
              `INSERT INTO history (user_id, url, title, visit_count, deleted, updated_at)
               VALUES (?, ?, ?, ?, ?, ?)
               ON CONFLICT(user_id, url) DO UPDATE SET
                 title = excluded.title,
                 visit_count = MAX(history.visit_count, excluded.visit_count),
                 deleted = excluded.deleted,
                 updated_at = excluded.updated_at`
            ).bind(userId, hUrl, title, visits, deleted, now)
          );
        }
        stmts.push(
          env.DB.prepare(
            `DELETE FROM history WHERE user_id = ? AND url NOT IN (
               SELECT url FROM history WHERE user_id = ? ORDER BY updated_at DESC LIMIT ?
             )`
          ).bind(userId, userId, CAPS.history)
        );
      }

      // Encrypted Passwords (client-side AES-GCM ciphertext only, capped at 500 rows per user)
      if (Array.isArray(body.passwords)) {
        for (const p of body.passwords.slice(0, 100)) {
          const id = String(p.id || "").trim().slice(0, 64);
          const origin = String(p.origin || "").trim().slice(0, 255);
          const ciphertext = String(p.ciphertext || "").trim().slice(0, 4096);
          const salt = String(p.salt || "").trim().slice(0, 128);
          const deleted = p.deleted ? 1 : 0;
          if (!id || !origin || (!deleted && (!ciphertext || !salt))) continue;
          stmts.push(
            env.DB.prepare(
              `INSERT INTO passwords (user_id, id, origin, ciphertext, salt, deleted, updated_at)
               VALUES (?, ?, ?, ?, ?, ?, ?)
               ON CONFLICT(user_id, id) DO UPDATE SET
                 origin = excluded.origin,
                 ciphertext = excluded.ciphertext,
                 salt = excluded.salt,
                 deleted = excluded.deleted,
                 updated_at = excluded.updated_at`
            ).bind(userId, id, origin, deleted ? "" : ciphertext, salt, deleted, now)
          );
        }
        stmts.push(
          env.DB.prepare(
            `DELETE FROM passwords WHERE user_id = ? AND id NOT IN (
               SELECT id FROM passwords WHERE user_id = ? ORDER BY updated_at DESC LIMIT ?
             )`
          ).bind(userId, userId, CAPS.passwords)
        );
      }

      // Settings (1 row <= 16 KB)
      if (body.settings !== undefined && body.settings !== null) {
        const serialized = JSON.stringify(body.settings);
        if (new TextEncoder().encode(serialized).byteLength > CAPS.settingsBytes) {
          return new Response("Settings exceed 16 KB", { status: 413 });
        }
        stmts.push(
          env.DB.prepare(
            `INSERT INTO user_settings (user_id, payload, updated_at) VALUES (?, ?, ?)
             ON CONFLICT(user_id) DO UPDATE SET payload = excluded.payload, updated_at = excluded.updated_at`
          ).bind(userId, serialized, now)
        );
      }

      // Device heartbeat (capped at 10 devices per user)
      if (body.device && typeof body.device === "object") {
        const devId = String(body.device.id || "").trim().slice(0, 64);
        const devName = String(body.device.name || "Android").trim().slice(0, 80);
        if (devId) {
          stmts.push(
            env.DB.prepare(
              `INSERT INTO devices (user_id, device_id, device_name, last_seen_at, deleted)
               VALUES (?, ?, ?, ?, 0)
               ON CONFLICT(user_id, device_id) DO UPDATE SET
                 device_name = excluded.device_name,
                 last_seen_at = excluded.last_seen_at,
                 deleted = 0`
            ).bind(userId, devId, devName, now)
          );
          stmts.push(
            env.DB.prepare(
              `DELETE FROM devices WHERE user_id = ? AND device_id NOT IN (
                 SELECT device_id FROM devices WHERE user_id = ? ORDER BY last_seen_at DESC LIMIT ?
               )`
            ).bind(userId, userId, CAPS.devices)
          );
        }
      }

      if (stmts.length > 0) {
        await env.DB.batch(stmts);
      }
      return Response.json({ ok: true, serverTime: now });
    }

    // 3. Full Account Deletion: DELETE /account
    if (request.method === "DELETE" && url.pathname === "/account") {
      if (!env.SUPABASE_SERVICE_ROLE_KEY) {
        return new Response("Service role key not configured", { status: 500 });
      }
      const baseUrl = env.SUPABASE_URL.replace(/\/+$/, "");

      await env.DB.batch([
        env.DB.prepare("DELETE FROM bookmarks WHERE user_id = ?").bind(userId),
        env.DB.prepare("DELETE FROM history WHERE user_id = ?").bind(userId),
        env.DB.prepare("DELETE FROM passwords WHERE user_id = ?").bind(userId),
        env.DB.prepare("DELETE FROM user_settings WHERE user_id = ?").bind(userId),
        env.DB.prepare("DELETE FROM devices WHERE user_id = ?").bind(userId),
      ]);

      const adminHeaders = env.SUPABASE_SERVICE_ROLE_KEY.startsWith("sb_secret_")
        ? { apikey: env.SUPABASE_SERVICE_ROLE_KEY }
        : {
            apikey: env.SUPABASE_SERVICE_ROLE_KEY,
            Authorization: `Bearer ${env.SUPABASE_SERVICE_ROLE_KEY}`,
          };

      // Delete avatar from Supabase Storage (ignore 404 for preset/initials users)
      await fetch(`${baseUrl}/storage/v1/object/avatars/${userId}/avatar.webp`, {
        method: "DELETE",
        headers: adminHeaders,
      });

      // Delete Supabase Auth user
      const delResp = await fetch(`${baseUrl}/auth/v1/admin/users/${userId}`, {
        method: "DELETE",
        headers: adminHeaders,
      });
      if (!delResp.ok) {
        return new Response("Failed to delete auth user", { status: 502 });
      }
      return Response.json({ deleted: true });
    }

    return new Response("Not Found", { status: 404 });
  },

  // Scheduled Cron Trigger (every 3 days) to prevent Supabase free-tier inactivity pause
  async scheduled(_event, env) {
    const baseUrl = env.SUPABASE_URL.replace(/\/+$/, "");
    await fetch(`${baseUrl}/auth/v1/health`, {
      headers: { apikey: env.SUPABASE_ANON_KEY },
    });
  },
};
