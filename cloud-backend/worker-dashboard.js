// ============================================================================
// Browser Revived — Cloudflare Sync Worker (Zero-Dependency Dashboard Edition)
// Paste directly into Cloudflare Dashboard -> Workers -> Edit Code.
// Uses built-in Web Crypto API to verify Supabase JWKS (ES256 / RS256).
//
// Required Worker Bindings & Secrets in Cloudflare Dashboard:
//   - DB                        (D1 database binding)
//   - SUPABASE_URL              (Text: https://<project-ref>.supabase.co)
//   - SUPABASE_ANON_KEY         (Text: your Supabase anon/publishable key)
//   - SUPABASE_SERVICE_ROLE_KEY (SECRET ONLY: never put in the Android APK!)
//   - Cron Trigger:             0 0 */3 * *
// ============================================================================

const MAX_BODY_BYTES = 100 * 1024;
const RATE_LIMIT_WINDOW_MS = 60_000;
const RATE_LIMIT_SYNC_MAX = 30;    // max 30 /sync requests per minute per IP
const RATE_LIMIT_DELETE_MAX = 5;   // max 5 /account deletes per minute per IP
const rateBuckets = new Map();

function checkRateLimit(request, maxPerMin) {
  const ip = request.headers.get("CF-Connecting-IP") || "unknown";
  const key = `${ip}:${maxPerMin}`;
  const now = Date.now();
  let bucket = rateBuckets.get(key);
  if (!bucket || now - bucket.start >= RATE_LIMIT_WINDOW_MS) {
    bucket = { start: now, count: 1 };
    rateBuckets.set(key, bucket);
    if (rateBuckets.size > 2000) {
      for (const [k, v] of rateBuckets) {
        if (now - v.start >= RATE_LIMIT_WINDOW_MS) rateBuckets.delete(k);
      }
    }
    return true;
  }
  bucket.count += 1;
  return bucket.count <= maxPerMin;
}
const CAPS = {
  bookmarks: 1000,
  history: 1000,
  passwords: 500,
  devices: 10,
  settingsBytes: 16 * 1024,
  titleChars: 200,
  urlChars: 2048,
};

let jwksCache = { url: "", keys: [], fetchedAt: 0 };

function base64UrlToBytes(str) {
  const pad = "=".repeat((4 - (str.length % 4)) % 4);
  const b64 = (str + pad).replace(/-/g, "+").replace(/_/g, "/");
  const bin = atob(b64);
  const out = new Uint8Array(bin.length);
  for (let i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i);
  return out;
}

async function getJwksKeys(supabaseUrl, forceRefresh = false) {
  const url = `${supabaseUrl}/auth/v1/.well-known/jwks.json`;
  const now = Date.now();
  if (!forceRefresh && jwksCache.url === url && jwksCache.keys.length > 0 && now - jwksCache.fetchedAt < 5 * 60_000) {
    return jwksCache.keys;
  }
  const resp = await fetch(url);
  if (!resp.ok) throw new Error("Failed to fetch JWKS");
  const json = await resp.json();
  jwksCache = { url, keys: Array.isArray(json.keys) ? json.keys : [], fetchedAt: now };
  return jwksCache.keys;
}

async function verifySupabaseJwt(token, supabaseUrl) {
  const parts = token.split(".");
  if (parts.length !== 3) throw new Error("Malformed JWT");
  const header = JSON.parse(new TextDecoder().decode(base64UrlToBytes(parts[0])));
  const payload = JSON.parse(new TextDecoder().decode(base64UrlToBytes(parts[1])));

  const nowSec = Math.floor(Date.now() / 1000);
  if (typeof payload.exp !== "number" || payload.exp <= nowSec) throw new Error("Expired");
  if (payload.iss !== `${supabaseUrl}/auth/v1`) throw new Error("Bad issuer");
  const audOk = payload.aud === "authenticated" || (Array.isArray(payload.aud) && payload.aud.includes("authenticated"));
  if (!audOk || !payload.sub) throw new Error("Bad audience/subject");

  let keys = await getJwksKeys(supabaseUrl, false);
  let jwk = keys.find((k) => !header.kid || k.kid === header.kid);
  if (!jwk) {
    keys = await getJwksKeys(supabaseUrl, true);
    jwk = keys.find((k) => !header.kid || k.kid === header.kid);
  }
  if (!jwk) throw new Error("No matching JWK");

  let importAlgo;
  let verifyAlgo;
  if (header.alg === "ES256") {
    importAlgo = { name: "ECDSA", namedCurve: "P-256" };
    verifyAlgo = { name: "ECDSA", hash: "SHA-256" };
  } else if (header.alg === "RS256") {
    importAlgo = { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" };
    verifyAlgo = { name: "RSASSA-PKCS1-v1_5" };
  } else {
    throw new Error("Unsupported alg");
  }

  const cryptoKey = await crypto.subtle.importKey("jwk", jwk, importAlgo, false, ["verify"]);
  const sigBytes = base64UrlToBytes(parts[2]);
  const dataBytes = new TextEncoder().encode(`${parts[0]}.${parts[1]}`);
  const ok = await crypto.subtle.verify(verifyAlgo, cryptoKey, sigBytes, dataBytes);
  if (!ok) throw new Error("Bad signature");
  return payload;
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
  if (!auth.startsWith("Bearer ")) return new Response("Unauthorized", { status: 401 });
  const token = auth.slice(7).trim();
  const baseUrl = env.SUPABASE_URL.replace(/\/+$/, "");
  try {
    const payload = await verifySupabaseJwt(token, baseUrl);
    if (!isValid13PlusMetadata(payload.user_metadata)) {
      return new Response("Invalid account metadata", { status: 403 });
    }
    return payload.sub;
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

    const limit = (request.method === "DELETE" && url.pathname === "/account")
      ? RATE_LIMIT_DELETE_MAX
      : RATE_LIMIT_SYNC_MAX;
    if (!checkRateLimit(request, limit)) {
      return new Response("Too Many Requests", {
        status: 429,
        headers: { "Retry-After": "60" },
      });
    }

    const authResult = await authenticate(request, env);
    if (authResult instanceof Response) return authResult;
    const userId = authResult;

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

    if (request.method === "POST" && url.pathname === "/sync") {
      const parsed = await readBoundedJson(request);
      if (parsed.error === 413) return new Response("Payload Too Large", { status: 413 });
      if (parsed.error === 400 || !parsed.data || typeof parsed.data !== "object") {
        return new Response("Invalid JSON", { status: 400 });
      }
      const body = parsed.data;
      const now = Date.now();
      const stmts = [];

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

      await fetch(`${baseUrl}/storage/v1/object/avatars/${userId}/avatar.webp`, {
        method: "DELETE",
        headers: adminHeaders,
      });

      const delResp = await fetch(`${baseUrl}/auth/v1/admin/users/${userId}`, {
        method: "DELETE",
        headers: adminHeaders,
      });
      if (!delResp.ok) return new Response("Failed to delete auth user", { status: 502 });
      return Response.json({ deleted: true });
    }

    return new Response("Not Found", { status: 404 });
  },

  async scheduled(_event, env) {
    const baseUrl = env.SUPABASE_URL.replace(/\/+$/, "");
    await fetch(`${baseUrl}/auth/v1/health`, {
      headers: { apikey: env.SUPABASE_ANON_KEY },
    });
  },
};
