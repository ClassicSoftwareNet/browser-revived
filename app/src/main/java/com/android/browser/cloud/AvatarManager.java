package com.android.browser.cloud;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.graphics.RectF;
import android.net.Uri;
import android.util.Log;
import android.widget.ImageView;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Handles client-side 256x256 WebP avatar compression (~15-40 KB),
 * Supabase Storage upload ({user_id}/avatar.webp with upsert=true),
 * local device caching (to save free-tier egress), and zero-storage preset/initials avatars.
 */
public final class AvatarManager {
    private static final String TAG = "AvatarManager";
    private static final int TARGET_SIZE = 256;
    private static final int MAX_UPLOAD_BYTES = 190 * 1024; // Safety margin under 200 KB bucket cap
    private static final String CACHE_PREFS = "br_avatar_cache";
    private static final String KEY_CACHED_URL = "cached_url";

    public static final String[] PRESET_IDS = {
            "initials", "holo_blue", "emerald", "amber", "crimson", "slate"
    };

    private static final int[] PRESET_COLORS = {
            0xFF33B5E5, // initials (Holo Blue default)
            0xFF0099CC, // holo_blue
            0xFF2E7D32, // emerald
            0xFFEF6C00, // amber
            0xFFC62828, // crimson
            0xFF455A64  // slate
    };

    private AvatarManager() {}

    public static File getLocalAvatarFile(Context context) {
        File dir = new File(context.getApplicationContext().getFilesDir(), "profile");
        if (!dir.exists()) dir.mkdirs();
        return new File(dir, "avatar.webp");
    }

    public static void clearLocalCache(Context context) {
        File f = getLocalAvatarFile(context);
        if (f.exists()) f.delete();
        context.getApplicationContext()
                .getSharedPreferences(CACHE_PREFS, Context.MODE_PRIVATE)
                .edit().clear().apply();
    }

    /**
     * Decodes any picked image Uri, center-crops to 256x256, strips EXIF, and compresses to WebP.
     */
    public static byte[] compressUriToWebp(Context context, Uri uri) throws Exception {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        try (InputStream is = context.getContentResolver().openInputStream(uri)) {
            if (is == null) throw new IllegalArgumentException("Cannot open image");
            BitmapFactory.decodeStream(is, null, bounds);
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            throw new IllegalArgumentException("Invalid image");
        }

        int sample = 1;
        int minDim = Math.min(bounds.outWidth, bounds.outHeight);
        while (minDim / (sample * 2) >= TARGET_SIZE) {
            sample *= 2;
        }

        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = sample;
        Bitmap decoded;
        try (InputStream is = context.getContentResolver().openInputStream(uri)) {
            decoded = BitmapFactory.decodeStream(is, null, opts);
        }
        if (decoded == null) throw new IllegalArgumentException("Failed to decode image");

        int w = decoded.getWidth();
        int h = decoded.getHeight();
        int side = Math.min(w, h);
        int x = (w - side) / 2;
        int y = (h - side) / 2;

        Bitmap square = Bitmap.createBitmap(TARGET_SIZE, TARGET_SIZE, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(square);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        canvas.drawBitmap(decoded, new Rect(x, y, x + side, y + side),
                new Rect(0, 0, TARGET_SIZE, TARGET_SIZE), paint);
        decoded.recycle();

        byte[] bytes = compressWebp(square, 80);
        if (bytes.length > MAX_UPLOAD_BYTES) {
            bytes = compressWebp(square, 60);
        }
        square.recycle();
        if (bytes.length > MAX_UPLOAD_BYTES) {
            throw new IllegalStateException("Compressed avatar exceeds 200 KB limit");
        }
        return bytes;
    }

    @SuppressWarnings("deprecation")
    private static byte[] compressWebp(Bitmap bmp, int quality) {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        bmp.compress(Bitmap.CompressFormat.WEBP, quality, baos);
        return baos.toByteArray();
    }

    /**
     * Uploads WebP bytes to Supabase Storage at {user_id}/avatar.webp (upsert=true),
     * caches locally, and returns the cache-busted public URL (?v=<epoch>).
     */
    public static String uploadAvatar(Context context, SupabaseAuthClient authClient, byte[] webpBytes)
            throws Exception {
        if (!CloudConfig.isSupabaseConfigured()) {
            throw new IllegalStateException("Supabase is not configured");
        }
        String token = authClient.getValidAccessToken();
        String userId = authClient.getStore().getUserId();
        if (token == null || userId == null) {
            throw new IllegalStateException("Not signed in");
        }

        String objectPath = userId + "/avatar.webp";
        String uploadUrl = CloudConfig.SUPABASE_URL + "/storage/v1/object/avatars/" + objectPath;

        HttpURLConnection conn = (HttpURLConnection) new URL(uploadUrl).openConnection();
        try {
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(12000);
            conn.setReadTimeout(20000);
            conn.setDoOutput(true);
            conn.setRequestProperty("apikey", CloudConfig.SUPABASE_ANON_KEY);
            conn.setRequestProperty("Authorization", "Bearer " + token);
            conn.setRequestProperty("Content-Type", "image/webp");
            conn.setRequestProperty("x-upsert", "true");
            conn.setFixedLengthStreamingMode(webpBytes.length);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(webpBytes);
            }
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                String errBody = "";
                try (InputStream es = conn.getErrorStream()) {
                    if (es != null) {
                        ByteArrayOutputStream eout = new ByteArrayOutputStream();
                        byte[] buf = new byte[1024];
                        int n;
                        while ((n = es.read(buf)) > 0) eout.write(buf, 0, n);
                        errBody = eout.toString("UTF-8");
                    }
                } catch (Exception ignored) {
                }
                throw new IllegalStateException("Avatar upload failed (HTTP " + code + "): " + errBody);
            }
        } finally {
            conn.disconnect();
        }

        String publicUrl = CloudConfig.SUPABASE_URL
                + "/storage/v1/object/public/avatars/" + objectPath
                + "?v=" + System.currentTimeMillis();

        // Save locally so we never re-download our own upload
        saveBytesToCache(context, publicUrl, webpBytes);
        return publicUrl;
    }

    /**
     * Deletes {user_id}/avatar.webp from Supabase Storage (if present) and clears local cache.
     */
    public static void deleteAvatar(Context context, SupabaseAuthClient authClient) {
        try {
            String token = authClient.getValidAccessToken();
            String userId = authClient.getStore().getUserId();
            if (token != null && userId != null && CloudConfig.isSupabaseConfigured()) {
                String deleteUrl = CloudConfig.SUPABASE_URL
                        + "/storage/v1/object/avatars/" + userId + "/avatar.webp";
                HttpURLConnection conn = (HttpURLConnection) new URL(deleteUrl).openConnection();
                try {
                    conn.setRequestMethod("DELETE");
                    conn.setConnectTimeout(10000);
                    conn.setReadTimeout(12000);
                    conn.setRequestProperty("apikey", CloudConfig.SUPABASE_ANON_KEY);
                    conn.setRequestProperty("Authorization", "Bearer " + token);
                    conn.getResponseCode(); // Ignore 404 if no custom photo existed
                } finally {
                    conn.disconnect();
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "Failed to delete remote avatar", e);
        } finally {
            clearLocalCache(context);
        }
    }

    /**
     * Loads avatar from local device cache if URL version matches; otherwise downloads once.
     * Falls back to a zero-storage preset/initials bitmap if no custom avatar is set.
     */
    public static Bitmap loadOrRenderAvatar(Context context, String avatarUrl,
            String presetId, String displayName) {
        if (avatarUrl != null && !avatarUrl.isEmpty() && avatarUrl.startsWith("https://")) {
            SharedPreferences prefs = context.getApplicationContext()
                    .getSharedPreferences(CACHE_PREFS, Context.MODE_PRIVATE);
            String cachedUrl = prefs.getString(KEY_CACHED_URL, null);
            File file = getLocalAvatarFile(context);
            if (avatarUrl.equals(cachedUrl) && file.exists()) {
                Bitmap local = decodeLocalFile(file);
                if (local != null) return local;
            }
            // Fetch once and cache locally
            try {
                HttpURLConnection conn = (HttpURLConnection) new URL(avatarUrl).openConnection();
                conn.setConnectTimeout(8000);
                conn.setReadTimeout(10000);
                try {
                    if (conn.getResponseCode() == 200) {
                        ByteArrayOutputStream baos = new ByteArrayOutputStream();
                        try (InputStream is = conn.getInputStream()) {
                            byte[] buf = new byte[4096];
                            int n;
                            int total = 0;
                            while ((n = is.read(buf)) > 0) {
                                total += n;
                                if (total > 220 * 1024) break;
                                baos.write(buf, 0, n);
                            }
                        }
                        byte[] data = baos.toByteArray();
                        Bitmap bmp = BitmapFactory.decodeByteArray(data, 0, data.length);
                        if (bmp != null) {
                            saveBytesToCache(context, avatarUrl, data);
                            return bmp;
                        }
                    }
                } finally {
                    conn.disconnect();
                }
            } catch (Exception e) {
                Log.w(TAG, "Avatar download failed, falling back to preset", e);
            }
        }
        return renderPresetAvatar(presetId, displayName, TARGET_SIZE);
    }

    private static void saveBytesToCache(Context context, String url, byte[] bytes) {
        try (FileOutputStream fos = new FileOutputStream(getLocalAvatarFile(context))) {
            fos.write(bytes);
            context.getApplicationContext()
                    .getSharedPreferences(CACHE_PREFS, Context.MODE_PRIVATE)
                    .edit().putString(KEY_CACHED_URL, url).apply();
        } catch (Exception e) {
            Log.w(TAG, "Failed to cache avatar locally", e);
        }
    }

    private static Bitmap decodeLocalFile(File file) {
        try (FileInputStream fis = new FileInputStream(file)) {
            return BitmapFactory.decodeStream(fis);
        } catch (Exception e) {
            return null;
        }
    }

    public static int getPresetColor(String presetId) {
        if (presetId != null) {
            for (int i = 0; i < PRESET_IDS.length; i++) {
                if (PRESET_IDS[i].equals(presetId)) return PRESET_COLORS[i];
            }
        }
        return PRESET_COLORS[0];
    }

    public static Bitmap toCircularBitmap(Bitmap src) {
        if (src == null) return null;
        int size = Math.min(src.getWidth(), src.getHeight());
        Bitmap out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(out);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        float r = size / 2f;
        canvas.drawCircle(r, r, r, paint);
        paint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.SRC_IN));
        int left = (src.getWidth() - size) / 2;
        int top = (src.getHeight() - size) / 2;
        canvas.drawBitmap(src, new Rect(left, top, left + size, top + size),
                new Rect(0, 0, size, size), paint);
        return out;
    }

    /**
     * Renders the classic circular guest/placeholder profile silhouette (circle + head & shoulders).
     */
    public static Bitmap renderGuestPlaceholder(int sizePx, boolean isLight) {
        Bitmap bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);
        float r = sizePx / 2f;

        // Outer circle background
        Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
        bg.setColor(isLight ? 0xFFBDBDBD : 0xFF555555);
        canvas.drawCircle(r, r, r, bg);

        // Clip silhouette cleanly inside the circle
        Bitmap fg = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888);
        Canvas fgCanvas = new Canvas(fg);
        Paint sil = new Paint(Paint.ANTI_ALIAS_FLAG);
        sil.setColor(isLight ? 0xFFF5F5F5 : 0xFFD0D0D0);
        // Head
        fgCanvas.drawCircle(r, sizePx * 0.37f, sizePx * 0.19f, sil);
        // Shoulders
        RectF shoulders = new RectF(sizePx * 0.16f, sizePx * 0.62f, sizePx * 0.84f, sizePx * 1.18f);
        fgCanvas.drawOval(shoulders, sil);

        Bitmap clipped = toCircularBitmap(fg);
        fg.recycle();
        if (clipped != null) {
            canvas.drawBitmap(clipped, 0, 0, null);
            clipped.recycle();
        }
        return bmp;
    }

    /**
     * Loads the user's circular profile picture (or initials if signed in without a photo,
     * or the classic silhouette placeholder if signed out) into a toolbar ImageView.
     */
    public static void loadToolbarAvatarAsync(final Context context, final ImageView target) {
        if (context == null || target == null) return;
        final float d = context.getResources().getDisplayMetrics().density;
        final int sizePx = Math.max(64, Math.round(36 * d));
        final boolean isLight = com.android.browser.ThemeHelper.getPalette(context).isLight;
        final SecureAuthStore store = new SecureAuthStore(context);

        if (!store.isSignedIn()) {
            target.setImageBitmap(renderGuestPlaceholder(sizePx, isLight));
            return;
        }

        final String displayName = store.getDisplayName();
        final String avatarUrl = store.getAvatarUrl();
        final String preset = store.getAvatarPreset();

        // Immediate placeholder (initials) while checking local cache / network
        target.setImageBitmap(renderPresetAvatar(preset, displayName, sizePx));

        com.android.browser.BackgroundHandler.execute(new Runnable() {
            @Override
            public void run() {
                Bitmap loaded = loadOrRenderAvatar(context, avatarUrl, preset, displayName);
                Bitmap circular = toCircularBitmap(loaded);
                final Bitmap finalBmp = (circular != null)
                        ? Bitmap.createScaledBitmap(circular, sizePx, sizePx, true)
                        : null;
                if (finalBmp != null) {
                    target.post(new Runnable() {
                        @Override
                        public void run() {
                            target.setImageBitmap(finalBmp);
                        }
                    });
                }
            }
        });
    }

    public static void openAccountSyncSettings(Context context) {
        if (context == null) return;
        android.content.Intent intent = new android.content.Intent(
                context, com.android.browser.BrowserPreferencesPage.class);
        intent.putExtra(android.preference.PreferenceActivity.EXTRA_SHOW_FRAGMENT,
                com.android.browser.preferences.AccountSyncPreferencesFragment.class.getName());
        context.startActivity(intent);
    }

    public static Bitmap renderPresetAvatar(String presetId, String displayName, int sizePx) {
        Bitmap bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);

        Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
        bg.setColor(getPresetColor(presetId));
        float r = sizePx / 2f;
        canvas.drawCircle(r, r, r, bg);

        String initials = extractInitials(displayName);
        Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
        text.setColor(Color.WHITE);
        text.setTextSize(sizePx * 0.42f);
        text.setFakeBoldText(true);
        text.setTextAlign(Paint.Align.CENTER);
        Paint.FontMetrics fm = text.getFontMetrics();
        float baseline = r - (fm.ascent + fm.descent) / 2f;
        canvas.drawText(initials, r, baseline, text);
        return bmp;
    }

    private static String extractInitials(String name) {
        if (name == null || name.trim().isEmpty()) return "?";
        String[] parts = name.trim().split("\\s+");
        if (parts.length >= 2 && !parts[0].isEmpty() && !parts[1].isEmpty()) {
            return ("" + Character.toUpperCase(parts[0].charAt(0))
                    + Character.toUpperCase(parts[1].charAt(0)));
        }
        String s = parts[0];
        return s.length() >= 2
                ? ("" + Character.toUpperCase(s.charAt(0)) + Character.toUpperCase(s.charAt(1)))
                : ("" + Character.toUpperCase(s.charAt(0)));
    }
}
