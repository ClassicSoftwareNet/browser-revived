// ============================================================================
// Browser Revived — Cloudflare Crash-Log Worker
// Receives opt-in crash reports (disabled by default in the browser) and
// forwards sanitized stack traces to a private Discord webhook.
// Stores zero data on disk or in any database.
//
// Required Worker Secret in Cloudflare Dashboard:
//   - DISCORD_WEBHOOK_URL (Secret)
// ============================================================================

const RATE_WINDOW_MS = 60_000;
const RATE_MAX_PER_IP = 5; // max 5 crash reports per minute per IP
const ipBuckets = new Map();

function isAllowed(request) {
  const ip = request.headers.get("CF-Connecting-IP") || "unknown";
  const now = Date.now();
  let bucket = ipBuckets.get(ip);
  if (!bucket || now - bucket.start >= RATE_WINDOW_MS) {
    bucket = { start: now, count: 1 };
    ipBuckets.set(ip, bucket);
    if (ipBuckets.size > 2000) {
      for (const [k, v] of ipBuckets) {
        if (now - v.start >= RATE_WINDOW_MS) ipBuckets.delete(k);
      }
    }
    return true;
  }
  bucket.count += 1;
  return bucket.count <= RATE_MAX_PER_IP;
}

export default {
  async fetch(request, env) {
    if (request.method !== "POST") {
      return new Response("Method Not Allowed", { status: 405 });
    }

    if (!isAllowed(request)) {
      return new Response("Too Many Requests", {
        status: 429,
        headers: { "Retry-After": "60" },
      });
    }

    const contentLength = Number(request.headers.get("content-length") || "0");
    if (contentLength > 16384) {
      return new Response("Payload Too Large", { status: 413 });
    }

    let data;
    try {
      data = await request.json();
    } catch {
      return new Response("Invalid JSON", { status: 400 });
    }

    const trace = typeof data.trace === "string" ? data.trace.trim() : "";
    if (!trace || trace.length < 10) {
      return new Response("Missing crash trace", { status: 400 });
    }

    const sanitize = (s) =>
      String(s || "unknown")
        .replace(/@(everyone|here)/gi, "@ $1")
        .replace(/<@/g, "< @")
        .replace(/```/g, "'''");

    const redactMessages = (raw) =>
      raw
        .split(/\r?\n/)
        .map((line) => {
          const trimmed = line.trim();
          if (trimmed.startsWith("at ") || trimmed.startsWith("... ")) return line;
          if (trimmed.startsWith("Caused by: ")) {
            const rest = trimmed.slice("Caused by: ".length);
            const idx = rest.indexOf(":");
            return "Caused by: " + (idx > 0 ? rest.slice(0, idx) : rest);
          }
          if (trimmed.startsWith("Suppressed: ")) {
            const rest = trimmed.slice("Suppressed: ".length);
            const idx = rest.indexOf(":");
            return "Suppressed: " + (idx > 0 ? rest.slice(0, idx) : rest);
          }
          const idx = line.indexOf(":");
          return idx > 0 ? line.slice(0, idx) : line;
        })
        .join("\n");

    const appVersion = sanitize(data.appVersion).slice(0, 40);
    const androidVersion = sanitize(data.androidVersion).slice(0, 40);
    const deviceModel = sanitize(data.deviceModel).slice(0, 80);
    const cleanTrace = sanitize(redactMessages(trace)).slice(0, 1650);

    const content =
      `**Browser Revived Crash Report**\n` +
      `**App:** ${appVersion} | **Android:** ${androidVersion} | **Device:** ${deviceModel}\n` +
      "```\n" +
      cleanTrace +
      "\n```";

    if (!env.DISCORD_WEBHOOK_URL) {
      return new Response("Webhook not configured", { status: 500 });
    }

    const resp = await fetch(env.DISCORD_WEBHOOK_URL, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({
        content,
        allowed_mentions: { parse: [] },
      }),
    });

    if (!resp.ok) {
      return new Response("Upstream error", { status: 502 });
    }

    return new Response("OK", { status: 200 });
  },
};
