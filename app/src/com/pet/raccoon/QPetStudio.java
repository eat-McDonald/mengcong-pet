package com.xpeng.mengcong;

import android.graphics.Bitmap;
import android.graphics.PointF;
import android.media.FaceDetector;
import android.os.SystemClock;

/**
 * 车机本地算力把一张普通照片做成「Q 版贴纸萌宠」，全程不联网、不依赖模型文件：
 * 抠主体 → 柔光磨皮 + 提亮 → 放大眼睛 + 腮红 → 换紫色渐变底 → 白描边贴纸边。
 *
 * 要接生成式模型（AnimeGAN / SD-Turbo 的 ONNX 或 TFLite）时，
 * 只需把 make() 里第 2、3 步换成模型推理，其余合成逻辑不用动。
 */
public final class QPetStudio {

    /** 处理边长上限，越大越清晰越慢 */
    public static final int MAX_SIDE = 900;

    public static class Result {
        /** 贴纸版（带紫色渐变底），直接显示用 */
        public Bitmap sticker;
        /** 透明底版（右上留白），当素材用 */
        public Bitmap cutout;
        public long ms;
        public int w, h;
        public boolean face;
        public String note = "";
    }

    public static Result make(Bitmap src) {
        long t0 = SystemClock.elapsedRealtime();
        Result r = new Result();
        int sw = src.getWidth(), sh = src.getHeight();
        float sc = Math.min(1f, MAX_SIDE / (float) Math.max(sw, sh));
        int W = Math.max(8, Math.round(sw * sc));
        int H = Math.max(8, Math.round(sh * sc));
        if ((W & 1) == 1) W++;
        if ((H & 1) == 1) H++;
        Bitmap scaled = Bitmap.createScaledBitmap(src, W, H, true);
        r.w = W;
        r.h = H;

        int[] px = new int[W * H];
        scaled.getPixels(px, 0, W, 0, 0, W, H);

        // 2) 柔光磨皮（两次盒式模糊，边缘处保留细节）+ 提亮提饱和
        int[] blur = px.clone();
        int radius = Math.max(2, W / 110);
        boxBlur(blur, W, H, radius);
        boxBlur(blur, W, H, radius);
        float[] edge = sobel(px, W, H);
        for (int i = 0; i < px.length; i++) {
            float keep = Math.min(1f, edge[i] / 48f);
            px[i] = beauty(mix(px[i], blur[i], 0.92f * (1f - keep)));
        }

        // 3) 人脸：只做腮红（眼睛放大在 8295P 上会把瞳孔撑白发假，先关掉）
        float[] eyes = new float[3];
        r.face = findFace(scaled, W, H, eyes);
        if (r.face) {
            float ed = Math.max(8f, eyes[2]);
            blush(px, W, H, eyes[0] - ed * 0.82f, eyes[1] + ed * 0.95f, ed * 0.46f);
            blush(px, W, H, eyes[0] + ed * 0.82f, eyes[1] + ed * 0.95f, ed * 0.46f);
        } else {
            r.note = "没识别到正脸，只做了磨皮 + 贴纸化";
        }

        // 1) 抠主体（放在变形之后，保证轮廓跟最终画面一致）
        float[] mask = subjectMask(px, W, H);

        // 4) 合成：一律换紫渐变底 + 白描边。哪怕背景很花也不许退回原照片
        r.sticker = compose(px, mask, W, H, true, true);
        r.cutout = compose(px, mask, W, H, false, true);
        r.ms = SystemClock.elapsedRealtime() - t0;
        return r;
    }

    // ---------- 合成 ----------

    private static Bitmap compose(int[] px, float[] mask, int W, int H, boolean withBg, boolean useRing) {
        int[] dil = dilateMask(mask, W, H, 6);
        int[] out = new int[W * H];
        for (int y = 0; y < H; y++) {
            int bgc = withBg ? gradient(y, H) : 0x00000000;
            int br = (bgc >> 16) & 255, bg = (bgc >> 8) & 255, bb = bgc & 255;
            for (int x = 0; x < W; x++) {
                int i = y * W + x;
                float a = Math.min(1f, Math.max(0f, mask[i]));
                int c = px[i];
                int pr = (c >> 16) & 255, pg = (c >> 8) & 255, pb = c & 255;
                float rr = dil[i] / 255f;
                float ring = useRing ? Math.min(1f, Math.max(0f, (rr - a) * 2.4f)) : 0f;
                int r0 = (int) (br * (1 - a) + pr * a);
                int g0 = (int) (bg * (1 - a) + pg * a);
                int b0 = (int) (bb * (1 - a) + pb * a);
                r0 = (int) (r0 * (1 - ring) + 255 * ring);
                g0 = (int) (g0 * (1 - ring) + 255 * ring);
                b0 = (int) (b0 * (1 - ring) + 255 * ring);
                float alpha = withBg ? 1f : Math.min(1f, Math.max(a, ring));
                out[i] = ((int) (alpha * 255) << 24) | (r0 << 16) | (g0 << 8) | b0;
            }
        }
        return Bitmap.createBitmap(out, W, H, Bitmap.Config.ARGB_8888);
    }

    private static int gradient(int y, int H) {
        float t = y / (float) (H - 1);
        int[] ys = {0, 0, 0};
        int[][] cs = {{190, 160, 250}, {240, 222, 255}, {250, 246, 255}};
        if (t < 0.45f) {
            float k = t / 0.45f;
            return blend(cs[0], cs[1], k);
        } else if (t < 0.78f) {
            float k = (t - 0.45f) / 0.33f;
            return blend(cs[1], cs[2], k);
        }
        return blend(cs[2], cs[2], 0f);
    }

    private static int blend(int[] a, int[] b, float k) {
        return (((int) (a[0] + (b[0] - a[0]) * k)) << 16)
                | (((int) (a[1] + (b[1] - a[1]) * k)) << 8)
                | ((int) (a[2] + (b[2] - a[2]) * k));
    }

    /** 把前景 mask 向外扩 r 像素再羽化，用来做白描边 */
    private static int[] dilateMask(float[] mask, int W, int H, int r) {
        int n = W * H;
        float[] cur = new float[n];
        for (int i = 0; i < n; i++) cur[i] = mask[i] > 0.5f ? 1f : 0f;
        for (int step = 0; step < r; step++) {
            float[] nxt = cur.clone();
            for (int y = 0; y < H; y++) {
                for (int x = 0; x < W; x++) {
                    int i = y * W + x;
                    if (cur[i] >= 1f) continue;
                    float m = 0f;
                    if (x > 0) m = Math.max(m, cur[i - 1]);
                    if (x < W - 1) m = Math.max(m, cur[i + 1]);
                    if (y > 0) m = Math.max(m, cur[i - W]);
                    if (y < H - 1) m = Math.max(m, cur[i + W]);
                    nxt[i] = m;
                }
            }
            cur = nxt;
        }
        blurMask(cur, W, H, 2);
        int[] out = new int[n];
        for (int i = 0; i < n; i++) out[i] = Math.round(Math.min(1f, cur[i]) * 255f);
        return out;
    }

    // ---------- 抠主体 ----------

    /**
     * 抠主体：不再靠单一边框色逐像素生展（背景一有货架、玻璃反光就漏），
     * 改成「四周条带取多个背景代表色 → 每个像素算到最近背景色的距离 → 只留和中心相连的最大连通域」。
     * 轮廓实在不可靠时退回中心椭圆，保证一定有干净贴纸外形，绝不整张原照片带过去。
     */
    private static float[] subjectMask(int[] p, int W, int H) {
        int n = W * H;
        int[] refs = borderColors(p, W, H, 6);
        boolean[] fg = new boolean[n];
        final float t1 = 30f, t2 = 78f;
        for (int i = 0; i < n; i++) {
            int c = p[i];
            int best = Integer.MAX_VALUE;
            for (int k = 0; k < refs.length; k++) {
                int d = dist(c, refs[k]);
                if (d < best) best = d;
            }
            fg[i] = best > (t1 + t2) * 0.5f;
        }
        fg = keepCenterComponent(fg, W, H);
        fg = dilate(fg, W, H);
        fg = erode(fg, W, H);
        int cnt = 0;
        for (int i = 0; i < n; i++) if (fg[i]) cnt++;
        float cov = cnt / (float) n;
        if (cov < 0.05f || cov > 0.95f) fg = centerEllipse(W, H);

        float[] m = new float[n];
        for (int i = 0; i < n; i++) m[i] = fg[i] ? 1f : 0f;
        blurMask(m, W, H, 3);
        blurMask(m, W, H, 3);
        return m;
    }

    /** 填掉主体内部的洞（额头高光、浅色皮肤会被误判成背景，透出紫底很难看） */
    private static boolean[] fillHoles(boolean[] fg, int W, int H) {
        int n = W * H;
        boolean[] outer = new boolean[n];
        int[] stack = new int[n];
        int sp = 0;
        for (int x = 0; x < W; x++) {
            int a = x, b = (H - 1) * W + x;
            if (!fg[a] && !outer[a]) { outer[a] = true; stack[sp++] = a; }
            if (!fg[b] && !outer[b]) { outer[b] = true; stack[sp++] = b; }
        }
        for (int y = 0; y < H; y++) {
            int a = y * W, b = y * W + W - 1;
            if (!fg[a] && !outer[a]) { outer[a] = true; stack[sp++] = a; }
            if (!fg[b] && !outer[b]) { outer[b] = true; stack[sp++] = b; }
        }
        while (sp > 0) {
            int j = stack[--sp];
            int x = j % W, y = j / W;
            if (x > 0 && !fg[j - 1] && !outer[j - 1]) { outer[j - 1] = true; stack[sp++] = j - 1; }
            if (x < W - 1 && !fg[j + 1] && !outer[j + 1]) { outer[j + 1] = true; stack[sp++] = j + 1; }
            if (y > 0 && !fg[j - W] && !outer[j - W]) { outer[j - W] = true; stack[sp++] = j - W; }
            if (y < H - 1 && !fg[j + W] && !outer[j + W]) { outer[j + W] = true; stack[sp++] = j + W; }
        }
        boolean[] out = new boolean[n];
        for (int i = 0; i < n; i++) out[i] = fg[i] || !outer[i];
        return out;
    }

    /** 四周条带聚类出最多 max 个背景代表色（占比 3% 以上才算） */
    private static int[] borderColors(int[] p, int W, int H, int max) {
        int[] hist = new int[4096];
        int[] sr = new int[4096];
        int[] sg = new int[4096];
        int[] sb = new int[4096];
        int band = Math.max(3, Math.min(10, Math.min(W, H) / 36));
        int total = 0;
        for (int y = 0; y < H; y++) {
            boolean topRow = (y < band);
            boolean bottomRow = (y >= H - band);
            for (int x = 0; x < W; x++) {
                boolean edge = topRow || bottomRow || x < band || x >= W - band;
                if (!edge) continue;
                int c = p[y * W + x];
                int r = (c >> 16) & 255, g = (c >> 8) & 255, b = c & 255;
                int key = ((r >> 4) << 8) | ((g >> 4) << 4) | (b >> 4);
                hist[key]++;
                sr[key] += r;
                sg[key] += g;
                sb[key] += b;
                total++;
            }
        }
        int need = Math.max(1, total / 30);
        int[] pick = new int[max];
        int cnt = 0;
        boolean[] used = new boolean[4096];
        for (int k = 0; k < max; k++) {
            int best = -1, bc = 0;
            for (int i = 0; i < 4096; i++) {
                if (used[i] || hist[i] < need) continue;
                if (hist[i] > bc) {
                    bc = hist[i];
                    best = i;
                }
            }
            if (best < 0) break;
            used[best] = true;
            pick[cnt++] = 0xFF000000 | ((sr[best] / bc) << 16) | ((sg[best] / bc) << 8) | (sb[best] / bc);
        }
        if (cnt == 0) pick[cnt++] = avgBorder(p, W, H);
        int[] res = new int[cnt];
        System.arraycopy(pick, 0, res, 0, cnt);
        return res;
    }

    /** 只保留跟画面中心相连的最大连通域，去掉零碎色块 */
    private static boolean[] keepCenterComponent(boolean[] fg, int W, int H) {
        int n = W * H;
        int[] label = new int[n];
        int[] stack = new int[n];
        int bestLabel = 0, bestSize = 0;
        int now = 0;
        int cx0 = W * 3 / 10, cx1 = W * 7 / 10, cy0 = H / 5, cy1 = H * 9 / 10;
        for (int i = 0; i < n; i++) {
            if (!fg[i] || label[i] != 0) continue;
            now++;
            int sp = 0;
            stack[sp++] = i;
            label[i] = now;
            int size = 0;
            boolean center = false;
            while (sp > 0) {
                int j = stack[--sp];
                size++;
                int x = j % W, y = j / W;
                if (x >= cx0 && x < cx1 && y >= cy0 && y < cy1) center = true;
                if (x > 0 && fg[j - 1] && label[j - 1] == 0) { label[j - 1] = now; stack[sp++] = j - 1; }
                if (x < W - 1 && fg[j + 1] && label[j + 1] == 0) { label[j + 1] = now; stack[sp++] = j + 1; }
                if (y > 0 && fg[j - W] && label[j - W] == 0) { label[j - W] = now; stack[sp++] = j - W; }
                if (y < H - 1 && fg[j + W] && label[j + W] == 0) { label[j + W] = now; stack[sp++] = j + W; }
            }
            if (center && size > bestSize) {
                bestSize = size;
                bestLabel = now;
            }
        }
        if (bestLabel == 0) {
            int[] sizes = new int[now + 1];
            for (int i = 0; i < n; i++) if (label[i] > 0) sizes[label[i]]++;
            for (int k = 1; k <= now; k++) {
                if (sizes[k] > bestSize) {
                    bestSize = sizes[k];
                    bestLabel = k;
                }
            }
        }
        boolean[] out = new boolean[n];
        if (bestLabel == 0) {
            System.arraycopy(fg, 0, out, 0, n);
            return out;
        }
        for (int i = 0; i < n; i++) out[i] = label[i] == bestLabel;
        return out;
    }

    /** 兜底轮廓：居中的椭圆 */
    private static boolean[] centerEllipse(int W, int H) {
        boolean[] out = new boolean[W * H];
        float cx = W * 0.5f, cy = H * 0.52f;
        float rx = W * 0.38f, ry = H * 0.47f;
        for (int y = 0; y < H; y++) {
            float ny = (y - cy) / ry;
            for (int x = 0; x < W; x++) {
                float nx = (x - cx) / rx;
                out[y * W + x] = nx * nx + ny * ny <= 1f;
            }
        }
        return out;
    }

    private static int avgBorder(int[] p, int W, int H) {
        long r = 0, g = 0, b = 0;
        int c = 0;
        for (int x = 0; x < W; x += 4) {
            for (int y = 0; y < 2; y++) {
                int q = p[(y == 0 ? 0 : H - 1) * W + x];
                r += (q >> 16) & 255; g += (q >> 8) & 255; b += q & 255; c++;
            }
        }
        return 0xFF000000 | ((int) (r / c) << 16) | ((int) (g / c) << 8) | (int) (b / c);
    }

    private static boolean[] dilate(boolean[] src, int W, int H) {
        boolean[] d = new boolean[src.length];
        for (int y = 0; y < H; y++) {
            for (int x = 0; x < W; x++) {
                boolean on = false;
                for (int dy = -1; dy <= 1 && !on; dy++) {
                    for (int dx = -1; dx <= 1; dx++) {
                        int xx = x + dx, yy = y + dy;
                        if (xx >= 0 && xx < W && yy >= 0 && yy < H && src[yy * W + xx]) { on = true; break; }
                    }
                }
                d[y * W + x] = on;
            }
        }
        return d;
    }

    private static boolean[] erode(boolean[] src, int W, int H) {
        boolean[] d = new boolean[src.length];
        for (int y = 0; y < H; y++) {
            for (int x = 0; x < W; x++) {
                boolean all = true;
                for (int dy = -1; dy <= 1 && all; dy++) {
                    for (int dx = -1; dx <= 1; dx++) {
                        int xx = x + dx, yy = y + dy;
                        if (xx < 0 || xx >= W || yy < 0 || yy >= H || !src[yy * W + xx]) { all = false; break; }
                    }
                }
                d[y * W + x] = all;
            }
        }
        return d;
    }

    // ---------- 基础图像运算 ----------

    private static int dist(int a, int b) {
        int r = Math.abs(((a >> 16) & 255) - ((b >> 16) & 255));
        int g = Math.abs(((a >> 8) & 255) - ((b >> 8) & 255));
        int bl = Math.abs((a & 255) - (b & 255));
        return r + g + bl;
    }

    private static int mix(int a, int b, float k) {
        if (k <= 0f) return a;
        if (k >= 1f) return b;
        int r = (int) (((a >> 16) & 255) * (1 - k) + ((b >> 16) & 255) * k);
        int g = (int) (((a >> 8) & 255) * (1 - k) + ((b >> 8) & 255) * k);
        int bl = (int) ((a & 255) * (1 - k) + (b & 255) * k);
        return (a & 0xFF000000) | (clamp(r) << 16) | (clamp(g) << 8) | clamp(bl);
    }

    private static int clamp(int v) {
        return v < 0 ? 0 : (v > 255 ? 255 : v);
    }

    /** 提亮 + 微加饱和，让皮肤干净一点 */
    private static int beauty(int c) {
        int r = (c >> 16) & 255, g = (c >> 8) & 255, b = c & 255;
        int l = (r * 77 + g * 151 + b * 28) >> 8;
        float sat = 1.10f;
        r = clamp((int) (l + (r - l) * sat));
        g = clamp((int) (l + (g - l) * sat));
        b = clamp((int) (l + (b - l) * sat));
        r = clamp((int) (r * 1.04f + 8));
        g = clamp((int) (g * 1.04f + 8));
        b = clamp((int) (b * 1.03f + 7));
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    private static void boxBlur(int[] p, int W, int H, int r) {
        if (r < 1) return;
        int[] tmp = new int[p.length];
        int win = 2 * r + 1;
        for (int y = 0; y < H; y++) {
            int row = y * W;
            int rs = 0, gs = 0, bs = 0;
            for (int x = -r; x <= r; x++) {
                int c = p[row + Math.min(W - 1, Math.max(0, x))];
                rs += (c >> 16) & 255; gs += (c >> 8) & 255; bs += c & 255;
            }
            for (int x = 0; x < W; x++) {
                tmp[row + x] = 0xFF000000 | ((rs / win) << 16) | ((gs / win) << 8) | (bs / win);
                int ca = p[row + Math.min(W - 1, Math.max(0, x - r))];
                int cb = p[row + Math.min(W - 1, Math.max(0, x + r + 1))];
                rs += ((cb >> 16) & 255) - ((ca >> 16) & 255);
                gs += ((cb >> 8) & 255) - ((ca >> 8) & 255);
                bs += (cb & 255) - (ca & 255);
            }
        }
        for (int x = 0; x < W; x++) {
            int rs = 0, gs = 0, bs = 0;
            for (int y = -r; y <= r; y++) {
                int c = tmp[Math.min(H - 1, Math.max(0, y)) * W + x];
                rs += (c >> 16) & 255; gs += (c >> 8) & 255; bs += c & 255;
            }
            for (int y = 0; y < H; y++) {
                p[y * W + x] = 0xFF000000 | ((rs / win) << 16) | ((gs / win) << 8) | (bs / win);
                int ca = tmp[Math.min(H - 1, Math.max(0, y - r)) * W + x];
                int cb = tmp[Math.min(H - 1, Math.max(0, y + r + 1)) * W + x];
                rs += ((cb >> 16) & 255) - ((ca >> 16) & 255);
                gs += ((cb >> 8) & 255) - ((ca >> 8) & 255);
                bs += (cb & 255) - (ca & 255);
            }
        }
    }

    private static void blurMask(float[] m, int W, int H, int r) {
        float[] t = new float[m.length];
        int win = 2 * r + 1;
        for (int y = 0; y < H; y++) {
            int row = y * W;
            float s = 0;
            for (int x = -r; x <= r; x++) s += m[row + Math.min(W - 1, Math.max(0, x))];
            for (int x = 0; x < W; x++) {
                t[row + x] = s / win;
                s += m[row + Math.min(W - 1, Math.max(0, x + r + 1))] - m[row + Math.min(W - 1, Math.max(0, x - r))];
            }
        }
        for (int x = 0; x < W; x++) {
            float s = 0;
            for (int y = -r; y <= r; y++) s += t[Math.min(H - 1, Math.max(0, y)) * W + x];
            for (int y = 0; y < H; y++) {
                m[y * W + x] = s / win;
                s += t[Math.min(H - 1, Math.max(0, y + r + 1)) * W + x] - t[Math.min(H - 1, Math.max(0, y - r)) * W + x];
            }
        }
    }

    private static float[] sobel(int[] p, int W, int H) {
        float[] e = new float[p.length];
        for (int y = 1; y < H - 1; y++) {
            for (int x = 1; x < W - 1; x++) {
                int i = y * W + x;
                int gx = lum(p[i - W + 1]) + 2 * lum(p[i + 1]) + lum(p[i + W + 1])
                        - lum(p[i - W - 1]) - 2 * lum(p[i - 1]) - lum(p[i + W - 1]);
                int gy = lum(p[i + W - 1]) + 2 * lum(p[i + W]) + lum(p[i + W + 1])
                        - lum(p[i - W - 1]) - 2 * lum(p[i - W]) - lum(p[i - W + 1]);
                e[i] = Math.min(255f, (float) Math.sqrt(gx * gx + gy * gy) / 4f);
            }
        }
        return e;
    }

    private static int lum(int c) {
        return (((c >> 16) & 255) * 77 + ((c >> 8) & 255) * 151 + (c & 255) * 28) >> 8;
    }

    // ---------- 眼睛放大 / 腮红 ----------

    /** 以脸为中心整体放大一点，做出「头更大」的 Q 版比例；边缘平滑衰减不撕裂 */
    private static void faceZoom(int[] p, int[] src, int W, int H, float cx, float cy, float rx, float ry, float zoom) {
        int x0 = Math.max(0, Math.round(cx - rx * 1.25f));
        int x1 = Math.min(W - 1, Math.round(cx + rx * 1.25f));
        int y0 = Math.max(0, Math.round(cy - ry * 1.25f));
        int y1 = Math.min(H - 1, Math.round(cy + ry * 1.25f));
        for (int y = y0; y <= y1; y++) {
            float ny = (y - cy) / ry;
            for (int x = x0; x <= x1; x++) {
                float nx = (x - cx) / rx;
                float d2 = nx * nx + ny * ny;
                if (d2 > 1.55f) continue;
                float k = d2 < 0.35f ? 1f : Math.max(0f, 1f - (d2 - 0.35f) / 1.2f);
                float s = 1f / (1f + (zoom - 1f) * k);
                int sx = Math.round(cx + (x - cx) * s), sy = Math.round(cy + (y - cy) * s);
                if (sx < 0 || sx >= W || sy < 0 || sy >= H) continue;
                p[y * W + x] = src[sy * W + sx];
            }
        }
    }

    private static void eyeZoom(int[] p, int[] src, int W, int H, int cx, int cy, float rad, float zoom) {
        int R = Math.round(rad);
        if (R < 5) return;
        for (int dy = -R; dy <= R; dy++) {
            int y = cy + dy;
            if (y < 0 || y >= H) continue;
            for (int dx = -R; dx <= R; dx++) {
                int x = cx + dx;
                if (x < 0 || x >= W) continue;
                float d = (float) Math.sqrt(dx * dx + dy * dy) / R;
                if (d > 1f) continue;
                float s = 1f / (1f + (zoom - 1f) * (float) Math.pow(1f - d * d, 1.5));
                int sx = Math.round(cx + dx * s), sy = Math.round(cy + dy * s);
                if (sx < 0 || sx >= W || sy < 0 || sy >= H) continue;
                p[y * W + x] = src[sy * W + sx];
            }
        }
    }

    private static void blush(int[] p, int W, int H, float cx, float cy, float rad) {
        int R = Math.round(rad);
        for (int dy = -R; dy <= R; dy++) {
            int y = Math.round(cy) + dy;
            if (y < 0 || y >= H) continue;
            for (int dx = -R; dx <= R; dx++) {
                int x = Math.round(cx) + dx;
                if (x < 0 || x >= W) continue;
                float d = (float) Math.sqrt(dx * dx + dy * dy) / R;
                if (d > 1f) continue;
                float k = 0.22f * (1f - d * d);
                int i = y * W + x;
                int c = p[i];
                int r = (c >> 16) & 255, g = (c >> 8) & 255, b = c & 255;
                r = clamp((int) (r + (255 - r) * k));
                g = clamp((int) (g + (165 - g) * k));
                b = clamp((int) (b + (150 - b) * k));
                p[i] = 0xFF000000 | (r << 16) | (g << 8) | b;
            }
        }
    }

    private static boolean findFace(Bitmap bm, int W, int H, float[] out) {
        try {
            Bitmap b565 = bm.copy(Bitmap.Config.RGB_565, false);
            if (b565 == null) return false;
            FaceDetector fd = new FaceDetector(W, H, 1);
            FaceDetector.Face[] faces = new FaceDetector.Face[1];
            int n = fd.findFaces(b565, faces);
            if (n < 1 || faces[0] == null) return false;
            PointF mid = new PointF();
            faces[0].getMidPoint(mid);
            float ed = faces[0].eyesDistance();
            if (ed < 4f) return false;
            out[0] = mid.x;
            out[1] = mid.y;
            out[2] = ed;
            return true;
        } catch (Throwable t) {
            return false;
        }
    }
}
