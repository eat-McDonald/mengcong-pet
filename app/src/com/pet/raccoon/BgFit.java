package com.xpeng.mengcong;

import android.content.Context;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 自定义背景素材的「画面适配」参数：全屏、2/3 分屏各存一套。
 * 一套 = 缩放 zoom + 水平位置 nx + 垂直位置 ny。
 * nx / ny 取 -1 ~ 1：-1 = 画面左(上)边贴住屏幕边，0 = 居中，1 = 右(下)边贴住。
 * 参数跟素材放一起（custom/&lt;文件名&gt;.fit），删素材时一起删掉。
 */
public class BgFit {

    public static final String M_FULL = "full";
    public static final String M_TWO3 = "two3";
    public static final float ZOOM_MIN = 1f;
    public static final float ZOOM_MAX = 2.5f;

    private BgFit() { }

    /** 按窗口宽高比挑档位：够宽（≥1.75，整屏 2:1）算全屏，其余按 2/3 分屏那套 */
    public static String modeOf(int w, int h) {
        if (w <= 0 || h <= 0) return M_FULL;
        return (w / (float) h) >= 1.75f ? M_FULL : M_TWO3;
    }

    /** 默认：刚好铺满、居中 */
    public static float[] def() {
        return new float[]{1f, 0f, 0f};
    }

    private static File fileOf(Context ctx, String name) {
        return new File(new File(ctx.getFilesDir(), "custom"), name + ".fit");
    }

    public static float[] read(Context ctx, String name, String mode) {
        if (name == null || name.length() == 0) return def();
        try {
            File f = fileOf(ctx, name);
            if (!f.isFile()) return def();
            float[] p = readAll(f).get(mode);
            return p == null ? def() : p;
        } catch (Throwable ignore) { }
        return def();
    }

    /** 存某一档：先把另一档读回来，整份写回，不会把另一档冲掉 */
    public static void save(Context ctx, String name, String mode, float zoom, float nx, float ny) {
        if (name == null || name.length() == 0) return;
        try {
            File f = fileOf(ctx, name);
            File d = f.getParentFile();
            if (d != null && !d.exists()) d.mkdirs();
            Map<String, float[]> all = f.isFile() ? readAll(f) : new LinkedHashMap<String, float[]>();
            all.put(mode, new float[]{clamp(zoom, ZOOM_MIN, ZOOM_MAX),
                    clamp(nx, -1f, 1f), clamp(ny, -1f, 1f)});
            StringBuilder sb = new StringBuilder();
            for (Map.Entry<String, float[]> e : all.entrySet()) {
                float[] p = e.getValue();
                sb.append(e.getKey()).append(' ')
                        .append(fmt(p[0])).append(' ')
                        .append(fmt(p[1])).append(' ')
                        .append(fmt(p[2])).append('\n');
            }
            FileOutputStream fo = new FileOutputStream(f);
            fo.write(sb.toString().getBytes("UTF-8"));
            fo.close();
        } catch (Throwable ignore) { }
    }

    /** 素材被删时把参数一起删掉，免得留垃圾 */
    public static void remove(Context ctx, String name) {
        if (name == null || name.length() == 0) return;
        try { fileOf(ctx, name).delete(); } catch (Throwable ignore) { }
    }

    private static Map<String, float[]> readAll(File f) throws Exception {
        Map<String, float[]> out = new LinkedHashMap<String, float[]>();
        long len = Math.min(f.length(), 4096L);
        byte[] buf = new byte[(int) len];
        FileInputStream in = new FileInputStream(f);
        int n = in.read(buf);
        in.close();
        String txt = new String(buf, 0, Math.max(0, n), "UTF-8");
        for (String ln : txt.split("\n")) {
            String s = ln.trim();
            if (s.length() == 0) continue;
            String[] p = s.split("\\s+");
            if (p.length < 4) continue;
            try {
                out.put(p[0], new float[]{clamp(Float.parseFloat(p[1]), ZOOM_MIN, ZOOM_MAX),
                        clamp(Float.parseFloat(p[2]), -1f, 1f),
                        clamp(Float.parseFloat(p[3]), -1f, 1f)});
            } catch (Throwable ignore) { }
        }
        return out;
    }

    private static String fmt(float v) {
        return String.format(Locale.US, "%.3f", v);
    }

    private static float clamp(float v, float lo, float hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }
}
