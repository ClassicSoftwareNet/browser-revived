package com.android.browser;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.text.TextUtils;
import android.view.Gravity;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.nio.charset.StandardCharsets;

/**
 * Self-contained ISO/IEC 18004 QR Code encoder (Byte mode, Level L, Versions 1-15)
 * and Share-as-QR dialog.
 */
public class QrCodeHelper {

    // Level L parameters for Versions 1..15 (index = version)
    private static final int[] TOTAL_CODEWORDS = {
            0, 26, 44, 70, 100, 134, 172, 196, 242, 292, 346, 404, 466, 532, 581, 655
    };
    private static final int[] EC_PER_BLOCK = {
            0, 7, 10, 15, 20, 26, 18, 20, 24, 30, 18, 20, 24, 26, 30, 22
    };
    private static final int[] NUM_BLOCKS = {
            0, 1, 1, 1, 1, 1, 2, 2, 2, 2, 4, 4, 4, 4, 4, 6
    };
    private static final int[][] ALIGN_POS = {
            {}, {},
            {6, 18}, {6, 22}, {6, 26}, {6, 30}, {6, 34},
            {6, 22, 38}, {6, 24, 42}, {6, 26, 46}, {6, 28, 50},
            {6, 30, 54}, {6, 32, 58}, {6, 34, 62},
            {6, 26, 46, 66}, {6, 26, 48, 70}
    };

    public static void showDialog(final Activity activity, final String title, final String url) {
        if (activity == null || activity.isFinishing() || TextUtils.isEmpty(url)) return;
        Bitmap qr = encodeToBitmap(url, 640);
        if (qr == null) {
            Toast.makeText(activity, R.string.qr_code_too_long, Toast.LENGTH_SHORT).show();
            return;
        }

        float d = activity.getResources().getDisplayMetrics().density;
        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        int pad = (int) (20 * d);
        root.setPadding(pad, pad, pad, (int) (12 * d));

        ImageView img = new ImageView(activity);
        int imgSize = (int) (240 * d);
        LinearLayout.LayoutParams imgLp = new LinearLayout.LayoutParams(imgSize, imgSize);
        img.setLayoutParams(imgLp);
        img.setImageBitmap(qr);
        img.setBackgroundColor(Color.WHITE);
        root.addView(img);

        if (!TextUtils.isEmpty(title)) {
            TextView tvTitle = new TextView(activity);
            tvTitle.setText(title);
            tvTitle.setTextSize(15f);
            tvTitle.setGravity(Gravity.CENTER_HORIZONTAL);
            tvTitle.setMaxLines(2);
            tvTitle.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            tlp.topMargin = (int) (14 * d);
            tvTitle.setLayoutParams(tlp);
            root.addView(tvTitle);
        }

        TextView tvUrl = new TextView(activity);
        tvUrl.setText(url);
        tvUrl.setTextSize(12f);
        tvUrl.setAlpha(0.75f);
        tvUrl.setGravity(Gravity.CENTER_HORIZONTAL);
        tvUrl.setMaxLines(3);
        tvUrl.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams ulp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        ulp.topMargin = (int) (6 * d);
        tvUrl.setLayoutParams(ulp);
        root.addView(tvUrl);

        new AlertDialog.Builder(activity)
                .setTitle(R.string.menu_share_qr)
                .setView(root)
                .setPositiveButton(R.string.qr_copy_url, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        ClipboardManager cm = (ClipboardManager)
                                activity.getSystemService(Context.CLIPBOARD_SERVICE);
                        if (cm != null) {
                            cm.setPrimaryClip(ClipData.newPlainText("URL", url));
                            Toast.makeText(activity, R.string.qr_url_copied, Toast.LENGTH_SHORT).show();
                        }
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    public static Bitmap encodeToBitmap(String text, int targetSizePx) {
        boolean[][] matrix = encode(text);
        if (matrix == null) return null;
        int n = matrix.length;
        int quiet = 4;
        int totalModules = n + quiet * 2;
        int scale = Math.max(2, targetSizePx / totalModules);
        int imgSize = totalModules * scale;
        int[] pixels = new int[imgSize * imgSize];
        java.util.Arrays.fill(pixels, Color.WHITE);
        for (int r = 0; r < n; r++) {
            for (int c = 0; c < n; c++) {
                if (matrix[r][c]) {
                    int y0 = (r + quiet) * scale;
                    int x0 = (c + quiet) * scale;
                    for (int dy = 0; dy < scale; dy++) {
                        int rowOff = (y0 + dy) * imgSize + x0;
                        for (int dx = 0; dx < scale; dx++) {
                            pixels[rowOff + dx] = Color.BLACK;
                        }
                    }
                }
            }
        }
        Bitmap bmp = Bitmap.createBitmap(imgSize, imgSize, Bitmap.Config.ARGB_8888);
        bmp.setPixels(pixels, 0, imgSize, 0, 0, imgSize, imgSize);
        return bmp;
    }

    private static boolean[][] encode(String text) {
        byte[] data = text.getBytes(StandardCharsets.UTF_8);
        int version = -1;
        for (int v = 1; v <= 15; v++) {
            int dataCap = TOTAL_CODEWORDS[v] - EC_PER_BLOCK[v] * NUM_BLOCKS[v];
            int headerBits = 4 + (v <= 9 ? 8 : 16);
            if (headerBits + data.length * 8 <= dataCap * 8) {
                version = v;
                break;
            }
        }
        if (version < 0) return null;

        int dataCap = TOTAL_CODEWORDS[version] - EC_PER_BLOCK[version] * NUM_BLOCKS[version];
        byte[] bitStream = buildDataCodewords(data, version, dataCap);
        byte[] allCodewords = addErrorCorrectionAndInterleave(bitStream, version);

        int size = 17 + 4 * version;
        boolean[][] modules = new boolean[size][size];
        boolean[][] isFunction = new boolean[size][size];

        drawFunctionPatterns(modules, isFunction, version);
        drawCodewords(modules, isFunction, allCodewords);

        // Evaluate all 8 masks and choose the lowest penalty
        int bestMask = 0;
        int bestPenalty = Integer.MAX_VALUE;
        for (int mask = 0; mask < 8; mask++) {
            applyMask(modules, isFunction, mask);
            drawFormatBits(modules, mask);
            int p = computePenalty(modules);
            if (p < bestPenalty) {
                bestPenalty = p;
                bestMask = mask;
            }
            applyMask(modules, isFunction, mask); // undo
        }
        applyMask(modules, isFunction, bestMask);
        drawFormatBits(modules, bestMask);
        return modules;
    }

    private static byte[] buildDataCodewords(byte[] data, int version, int dataCap) {
        byte[] out = new byte[dataCap];
        int bitPos = 0;
        // Mode indicator: 0100 (Byte mode)
        bitPos = appendBits(out, bitPos, 0x4, 4);
        // Character count indicator
        bitPos = appendBits(out, bitPos, data.length, version <= 9 ? 8 : 16);
        for (byte b : data) {
            bitPos = appendBits(out, bitPos, b & 0xFF, 8);
        }
        // Terminator (up to 4 zero bits)
        int maxBits = dataCap * 8;
        int term = Math.min(4, maxBits - bitPos);
        bitPos += term;
        // Pad to byte boundary
        int rem = bitPos % 8;
        if (rem != 0) bitPos += (8 - rem);
        // Pad bytes 0xEC, 0x11
        int byteIdx = bitPos / 8;
        boolean alt = true;
        while (byteIdx < dataCap) {
            out[byteIdx++] = (byte) (alt ? 0xEC : 0x11);
            alt = !alt;
        }
        return out;
    }

    private static int appendBits(byte[] out, int bitPos, int value, int numBits) {
        for (int i = numBits - 1; i >= 0; i--) {
            if (((value >>> i) & 1) != 0) {
                out[bitPos >>> 3] |= (byte) (1 << (7 - (bitPos & 7)));
            }
            bitPos++;
        }
        return bitPos;
    }

    private static byte[] addErrorCorrectionAndInterleave(byte[] data, int version) {
        int total = TOTAL_CODEWORDS[version];
        int ecLen = EC_PER_BLOCK[version];
        int blocks = NUM_BLOCKS[version];
        int numShortBlocks = blocks - (total % blocks);
        int shortBlockLen = total / blocks;
        int shortDataLen = shortBlockLen - ecLen;

        byte[][] dataBlocks = new byte[blocks][];
        byte[][] ecBlocks = new byte[blocks][];
        byte[] gen = rsGenerator(ecLen);

        int pos = 0;
        for (int b = 0; b < blocks; b++) {
            int dLen = shortDataLen + (b < numShortBlocks ? 0 : 1);
            byte[] block = new byte[dLen];
            System.arraycopy(data, pos, block, 0, dLen);
            pos += dLen;
            dataBlocks[b] = block;
            ecBlocks[b] = rsRemainder(block, gen);
        }

        byte[] result = new byte[total];
        int out = 0;
        int maxDataLen = shortDataLen + (numShortBlocks < blocks ? 1 : 0);
        for (int i = 0; i < maxDataLen; i++) {
            for (int b = 0; b < blocks; b++) {
                if (i < dataBlocks[b].length) {
                    result[out++] = dataBlocks[b][i];
                }
            }
        }
        for (int i = 0; i < ecLen; i++) {
            for (int b = 0; b < blocks; b++) {
                result[out++] = ecBlocks[b][i];
            }
        }
        return result;
    }

    private static byte[] rsGenerator(int degree) {
        byte[] poly = new byte[degree];
        poly[degree - 1] = 1;
        int root = 1;
        for (int i = 0; i < degree; i++) {
            for (int j = 0; j < degree; j++) {
                poly[j] = (byte) gfMul(poly[j] & 0xFF, root);
                if (j + 1 < degree) {
                    poly[j] ^= poly[j + 1];
                }
            }
            root = gfMul(root, 2);
        }
        return poly;
    }

    private static byte[] rsRemainder(byte[] data, byte[] gen) {
        byte[] rem = new byte[gen.length];
        for (byte b : data) {
            int factor = (b ^ rem[0]) & 0xFF;
            System.arraycopy(rem, 1, rem, 0, rem.length - 1);
            rem[rem.length - 1] = 0;
            for (int j = 0; j < gen.length; j++) {
                rem[j] ^= (byte) gfMul(gen[j] & 0xFF, factor);
            }
        }
        return rem;
    }

    private static int gfMul(int x, int y) {
        int z = 0;
        for (int i = 7; i >= 0; i--) {
            z = (z << 1) ^ ((z >>> 7) * 0x11D);
            z ^= ((y >>> i) & 1) * x;
        }
        return z;
    }

    private static void drawFunctionPatterns(boolean[][] m, boolean[][] fn, int version) {
        int size = m.length;
        // Timing patterns
        for (int i = 0; i < size; i++) {
            setFn(m, fn, 6, i, (i & 1) == 0);
            setFn(m, fn, i, 6, (i & 1) == 0);
        }
        // Finder patterns + separators
        drawFinder(m, fn, 3, 3);
        drawFinder(m, fn, size - 4, 3);
        drawFinder(m, fn, 3, size - 4);

        // Alignment patterns
        int[] ap = ALIGN_POS[version];
        for (int i = 0; i < ap.length; i++) {
            for (int j = 0; j < ap.length; j++) {
                if ((i == 0 && j == 0) || (i == 0 && j == ap.length - 1)
                        || (i == ap.length - 1 && j == 0)) {
                    continue;
                }
                drawAlignment(m, fn, ap[i], ap[j]);
            }
        }

        // Reserve format info areas + dark module
        for (int i = 0; i <= 8; i++) {
            if (i != 6) {
                setFn(m, fn, 8, i, false);
                setFn(m, fn, i, 8, false);
            }
        }
        for (int i = 0; i < 8; i++) {
            setFn(m, fn, size - 1 - i, 8, false);
            setFn(m, fn, 8, size - 1 - i, false);
        }
        setFn(m, fn, 8, size - 8, true); // dark module

        // Version info (versions 7+)
        if (version >= 7) {
            int rem = version;
            for (int i = 0; i < 12; i++) {
                rem = (rem << 1) ^ ((rem >>> 11) * 0x1F25);
            }
            int bits = (version << 12) | rem;
            for (int i = 0; i < 18; i++) {
                boolean bit = ((bits >>> i) & 1) != 0;
                int a = size - 11 + (i % 3);
                int b = i / 3;
                setFn(m, fn, a, b, bit);
                setFn(m, fn, b, a, bit);
            }
        }
    }

    private static void setFn(boolean[][] m, boolean[][] fn, int x, int y, boolean dark) {
        if (x >= 0 && y >= 0 && x < m.length && y < m.length) {
            m[y][x] = dark;
            fn[y][x] = true;
        }
    }

    private static void drawFinder(boolean[][] m, boolean[][] fn, int cx, int cy) {
        for (int dy = -4; dy <= 4; dy++) {
            for (int dx = -4; dx <= 4; dx++) {
                int dist = Math.max(Math.abs(dx), Math.abs(dy));
                boolean dark = (dist != 2 && dist != 4);
                setFn(m, fn, cx + dx, cy + dy, dark);
            }
        }
    }

    private static void drawAlignment(boolean[][] m, boolean[][] fn, int cx, int cy) {
        for (int dy = -2; dy <= 2; dy++) {
            for (int dx = -2; dx <= 2; dx++) {
                boolean dark = Math.max(Math.abs(dx), Math.abs(dy)) != 1;
                setFn(m, fn, cx + dx, cy + dy, dark);
            }
        }
    }

    private static void drawCodewords(boolean[][] m, boolean[][] fn, byte[] data) {
        int size = m.length;
        int bitIdx = 0;
        int totalBits = data.length * 8;
        for (int right = size - 1; right >= 1; right -= 2) {
            if (right == 6) right = 5;
            for (int vert = 0; vert < size; vert++) {
                for (int j = 0; j < 2; j++) {
                    int x = right - j;
                    boolean upward = ((right + 1) & 2) == 0;
                    int y = upward ? (size - 1 - vert) : vert;
                    if (!fn[y][x] && bitIdx < totalBits) {
                        m[y][x] = ((data[bitIdx >>> 3] >>> (7 - (bitIdx & 7))) & 1) != 0;
                        bitIdx++;
                    }
                }
            }
        }
    }

    private static void applyMask(boolean[][] m, boolean[][] fn, int mask) {
        int size = m.length;
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                if (fn[y][x]) continue;
                boolean invert;
                switch (mask) {
                    case 0: invert = ((x + y) % 2 == 0); break;
                    case 1: invert = (y % 2 == 0); break;
                    case 2: invert = (x % 3 == 0); break;
                    case 3: invert = ((x + y) % 3 == 0); break;
                    case 4: invert = ((x / 3 + y / 2) % 2 == 0); break;
                    case 5: invert = ((x * y) % 2 + (x * y) % 3 == 0); break;
                    case 6: invert = (((x * y) % 2 + (x * y) % 3) % 2 == 0); break;
                    default: invert = (((x + y) % 2 + (x * y) % 3) % 2 == 0); break;
                }
                if (invert) m[y][x] = !m[y][x];
            }
        }
    }

    private static void drawFormatBits(boolean[][] m, int mask) {
        int size = m.length;
        int data = (1 << 3) | mask; // EC Level L = 01
        int rem = data;
        for (int i = 0; i < 10; i++) {
            rem = (rem << 1) ^ ((rem >>> 9) * 0x537);
        }
        int bits = ((data << 10) | rem) ^ 0x5412;

        for (int i = 0; i <= 5; i++) m[i][8] = ((bits >>> i) & 1) != 0;
        m[7][8] = ((bits >>> 6) & 1) != 0;
        m[8][8] = ((bits >>> 7) & 1) != 0;
        m[8][7] = ((bits >>> 8) & 1) != 0;
        for (int i = 9; i < 15; i++) m[8][14 - i] = ((bits >>> i) & 1) != 0;

        for (int i = 0; i < 8; i++) m[8][size - 1 - i] = ((bits >>> i) & 1) != 0;
        for (int i = 8; i < 15; i++) m[size - 15 + i][8] = ((bits >>> i) & 1) != 0;
        m[size - 8][8] = true;
    }

    private static int computePenalty(boolean[][] m) {
        int size = m.length;
        int penalty = 0;
        // Horizontal & vertical runs
        for (int y = 0; y < size; y++) {
            int runH = 1, runV = 1;
            for (int x = 1; x < size; x++) {
                if (m[y][x] == m[y][x - 1]) {
                    runH++;
                    if (runH == 5) penalty += 3;
                    else if (runH > 5) penalty++;
                } else {
                    runH = 1;
                }
                if (m[x][y] == m[x - 1][y]) {
                    runV++;
                    if (runV == 5) penalty += 3;
                    else if (runV > 5) penalty++;
                } else {
                    runV = 1;
                }
            }
        }
        // 2x2 blocks
        for (int y = 0; y < size - 1; y++) {
            for (int x = 0; x < size - 1; x++) {
                boolean c = m[y][x];
                if (c == m[y][x + 1] && c == m[y + 1][x] && c == m[y + 1][x + 1]) {
                    penalty += 3;
                }
            }
        }
        return penalty;
    }
}
