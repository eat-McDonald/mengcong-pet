package com.xpeng.mengcong;

import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.SystemClock;
import android.provider.MediaStore;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * 检查更新全流程（参照鹏友助手 XPHelper 的 carRom 路线）：
 * 1) 查 GitHub Release（eat-McDonald/mengcong-pet 的 latest）拿版本号、更新说明、APK 下载地址
 * 2) 在车机内把 APK 下载到 /sdcard/Download/（MediaStore，不需要存储权限）
 * 3) 通过内置 AdbShell 执行 am start ... PackageInstallerActivity ... --user 0 拉起系统安装器
 *    （车机只认这条 adb 命令，App 自己直接拉安装器会被拦）
 * adb 没通时置为 ST_NEED_ADB，界面引导车主去小鹏 devtools 调试页打开无线调试、点一次「允许调试」。
 */
public final class Updater {

    public static final String REPO = "eat-McDonald/mengcong-pet";

    public static final int ST_IDLE = 0;
    public static final int ST_CHECKING = 1;
    public static final int ST_HAS_UPDATE = 2;
    public static final int ST_DOWNLOADING = 3;
    public static final int ST_INSTALLING = 4;
    public static final int ST_INSTALLED = 5;
    public static final int ST_NEED_ADB = 6;
    public static final int ST_DL_ERROR = 7;

    public static volatile int state = ST_IDLE;
    public static volatile String curVer = "";
    public static volatile String newVer = "";
    public static volatile String notes = "";
    public static volatile String assetUrl = "";
    public static volatile String assetName = "";
    public static volatile int progress = 0;
    public static volatile String detail = "";
    public static volatile String tip = "";
    public static volatile long tipAt = 0L;
    public static volatile String apkPath = "";

    private static final Object LOCK = new Object();

    private Updater() { }

    public static class UpdInfo {
        public String curVer;
        public String newVer;
        public String notes;
        public String assetUrl;
        public String assetName;
        public boolean hasUpdate;
        public String tip;
    }

    /** 查最新 Release：不碰界面状态，供后台线程/独立调用使用；失败抛异常。hasUpdate=false 时 tip 是「已是最新」 */
    public static UpdInfo fetch(Context ctx) throws Exception {
        UpdInfo r = new UpdInfo();
        r.curVer = verOf(ctx);
        HttpURLConnection c = null;
        try {
            URL url = new URL("https://api.github.com/repos/" + REPO + "/releases/latest");
            c = (HttpURLConnection) url.openConnection();
            c.setConnectTimeout(10000);
            c.setReadTimeout(12000);
            c.setRequestProperty("User-Agent", "mengcong-car");
            c.setRequestProperty("Accept", "application/vnd.github+json");
            int code = c.getResponseCode();
            if (code != 200) throw new Exception("HTTP " + code);
            String body = new String(readAll(c.getInputStream()), "UTF-8");
            JSONObject j = new JSONObject(body);
            String tag = j.optString("tag_name", "").trim();
            String v = tag;
            if (v.startsWith("v") || v.startsWith("V")) v = v.substring(1);
            r.newVer = v;
            r.notes = j.optString("body", "");
            JSONArray arr = j.optJSONArray("assets");
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject a = arr.getJSONObject(i);
                    String n = a.optString("name", "");
                    if (n.toLowerCase().endsWith(".apk")) {
                        r.assetUrl = a.optString("browser_download_url", "");
                        r.assetName = n;
                        break;
                    }
                }
            }
            if (v.length() == 0) throw new Exception("no tag");
            r.hasUpdate = cmpVer(v, r.curVer) > 0;
            if (!r.hasUpdate) r.tip = "已是最新版本 v" + r.curVer;
            else if (r.assetUrl.length() == 0) throw new Exception("no apk asset");
            return r;
        } finally {
            try { if (c != null) c.disconnect(); } catch (Throwable ignore) { }
        }
    }

    /** 界面用：开始检查（后台线程），结果写回静态字段，界面每帧读 */
    public static void check(final Context ctx) {
        if (state == ST_CHECKING || state == ST_DOWNLOADING || state == ST_INSTALLING) return;
        final Context app = ctx.getApplicationContext();
        state = ST_CHECKING;
        detail = "";
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    UpdInfo r = fetch(app);
                    curVer = r.curVer;
                    newVer = r.newVer;
                    notes = r.notes == null ? "" : r.notes;
                    assetUrl = r.assetUrl;
                    assetName = r.assetName;
                    if (!r.hasUpdate) {
                        state = ST_IDLE;
                        tipNow(r.tip);
                    } else {
                        progress = 0;
                        state = ST_HAS_UPDATE;
                    }
                } catch (Throwable e) {
                    state = ST_IDLE;
                    tipNow("检查失败，请检查网络");
                }
            }
        }, "mc-upd-check").start();
    }

    /** 界面用：从 GitHub 下载 APK 到 /sdcard/Download/，下完自动走 adb 安装 */
    public static void download(final Context ctx) {
        if (state != ST_HAS_UPDATE && state != ST_DL_ERROR) return;
        if (assetUrl == null || assetUrl.length() == 0) return;
        final Context app = ctx.getApplicationContext();
        state = ST_DOWNLOADING;
        progress = 0;
        detail = "";
        new Thread(new Runnable() {
            @Override public void run() {
                HttpURLConnection c = null;
                OutputStream os = null;
                Uri uri = null;
                try {
                    String fname = "mengcong-v" + newVer + ".apk";
                    URL u = new URL(assetUrl);
                    for (int hop = 0; hop < 6; hop++) {
                        c = (HttpURLConnection) u.openConnection();
                        c.setInstanceFollowRedirects(false);
                        c.setConnectTimeout(12000);
                        c.setReadTimeout(30000);
                        c.setRequestProperty("User-Agent", "mengcong-car");
                        int code = c.getResponseCode();
                        if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                            String loc = c.getHeaderField("Location");
                            c.disconnect();
                            c = null;
                            if (loc == null) break;
                            u = new URL(loc);
                            continue;
                        }
                        break;
                    }
                    if (c == null) throw new Exception("redirect");
                    int code = c.getResponseCode();
                    if (code != 200) throw new Exception("HTTP " + code);
                    long total = c.getContentLengthLong();
                    InputStream in = c.getInputStream();
                    Sink sink = openSink(app, fname);
                    os = sink.os;
                    uri = sink.uri;
                    byte[] buf = new byte[16384];
                    long got = 0;
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        os.write(buf, 0, n);
                        got += n;
                        if (total > 0) {
                            int p = (int) (got * 100L / total);
                            if (p != progress) progress = Math.max(0, Math.min(99, p));
                        }
                    }
                    os.flush();
                    os.close();
                    os = null;
                    if (uri != null) {
                        ContentValues p = new ContentValues();
                        p.put(MediaStore.MediaColumns.IS_PENDING, 0);
                        app.getContentResolver().update(uri, p, null, null);
                    }
                    if (got < 10000) throw new Exception("too small");
                    apkPath = sink.path;
                    progress = 100;
                    state = ST_INSTALLING;
                    runInstall(app);
                } catch (Throwable e) {
                    try { if (os != null) os.close(); } catch (Throwable ignore) { }
                    try {
                        if (uri != null) app.getContentResolver().delete(uri, null, null);
                    } catch (Throwable ignore) { }
                    state = ST_DL_ERROR;
                    detail = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                } finally {
                    try { if (c != null) c.disconnect(); } catch (Throwable ignore) { }
                }
            }
        }, "mc-upd-dl").start();
    }

    /** 界面用：重新尝试安装（已下载好或已拿到无线调试后点「重试安装」） */
    public static void install(final Context ctx) {
        if (state == ST_INSTALLING || state == ST_DOWNLOADING) return;
        final Context app = ctx.getApplicationContext();
        state = ST_INSTALLING;
        detail = "";
        new Thread(new Runnable() {
            @Override public void run() {
                runInstall(app);
            }
        }, "mc-upd-install").start();
    }

    private static void runInstall(Context app) {
        try {
            String path = apkPath;
            if (path == null || path.length() == 0 || !new File(path).exists()) {
                state = ST_DL_ERROR;
                detail = "安装包不存在";
                return;
            }
            int port = AdbShell.findPort();
            if (port == 0) {
                state = ST_NEED_ADB;
                detail = "127.0.0.1:5050 / 5555 连不上，车机无线调试还没开";
                return;
            }
            String cmd = "am start -n com.android.packageinstaller/.PackageInstallerActivity"
                    + " -a android.intent.action.VIEW"
                    + " -d \"file://" + path + "\""
                    + " -t \"application/vnd.android.package-archive\""
                    + " --user 0";
            String out = AdbShell.exec(cmd, port);
            boolean ok = out != null && !out.startsWith("ERR ")
                    && (out.length() == 0 || out.contains("Starting")
                    || !out.toLowerCase().contains("error"));
            if (ok) {
                state = ST_INSTALLED;
                detail = "";
            } else {
                state = ST_NEED_ADB;
                detail = out == null ? "" : out.trim();
            }
        } catch (Throwable e) {
            state = ST_NEED_ADB;
            detail = String.valueOf(e);
        }
    }

    /** 跳小鹏 devtools 的调试页（跟 XPHelper 的三个调试入口同款）：先走售后页 screenId 0，再试调试设置页，最后按包名打开 */
    public static boolean openDebugPage(Context ctx) {
        try {
            Intent i = new Intent("com.xiaopeng.devtools.aftersales");
            i.setPackage("com.xiaopeng.devtools");
            i.putExtra("screenId", 0);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(i);
            return true;
        } catch (Throwable ignore) { }
        try {
            Intent i = new Intent();
            i.setComponent(new ComponentName("com.xiaopeng.devtools",
                    "com.xiaopeng.devtools.view.usersettings.UserSettingsActivity"));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(i);
            return true;
        } catch (Throwable ignore) { }
        try {
            Intent i = ctx.getPackageManager().getLaunchIntentForPackage("com.xiaopeng.devtools");
            if (i != null) {
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(i);
                return true;
            }
        } catch (Throwable ignore) { }
        return false;
    }

    public static void setTip(String s) {
        tipNow(s);
    }

    private static void tipNow(String s) {
        tip = s == null ? "" : s;
        tipAt = SystemClock.uptimeMillis();
    }

    /* ---------------- 内部工具 ---------------- */

    private static final class Sink {
        OutputStream os;
        Uri uri;
        String path;
    }

    private static Sink openSink(Context app, String name) throws Exception {
        Sink s = new Sink();
        if (Build.VERSION.SDK_INT >= 29) {
            try {
                ContentResolver cr = app.getContentResolver();
                try {
                    Uri ex = queryOld(cr, name);
                    if (ex != null) cr.delete(ex, null, null);
                } catch (Throwable ignore) { }
                ContentValues v = new ContentValues();
                v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
                v.put(MediaStore.MediaColumns.MIME_TYPE, "application/vnd.android.package-archive");
                v.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
                v.put(MediaStore.MediaColumns.IS_PENDING, 1);
                Uri uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
                if (uri != null) {
                    OutputStream os = cr.openOutputStream(uri);
                    if (os != null) {
                        s.os = os;
                        s.uri = uri;
                        s.path = "/sdcard/Download/" + name;
                        return s;
                    }
                    cr.delete(uri, null, null);
                }
            } catch (Throwable ignore) { }
        }
        File dir = app.getExternalFilesDir(null);
        if (dir == null) dir = app.getFilesDir();
        File f = new File(dir, name);
        s.os = new FileOutputStream(f);
        s.path = f.getAbsolutePath();
        return s;
    }

    private static Uri queryOld(ContentResolver cr, String name) {
        Cursor cu = null;
        try {
            cu = cr.query(MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    new String[]{MediaStore.MediaColumns._ID},
                    MediaStore.MediaColumns.DISPLAY_NAME + "=?", new String[]{name}, null);
            if (cu != null && cu.moveToFirst()) {
                long id = cu.getLong(0);
                return Uri.withAppendedPath(MediaStore.Downloads.EXTERNAL_CONTENT_URI, String.valueOf(id));
            }
        } catch (Throwable ignore) {
        } finally {
            try { if (cu != null) cu.close(); } catch (Throwable ignore) { }
        }
        return null;
    }

    private static String verOf(Context ctx) {
        try {
            PackageManager pm = ctx.getPackageManager();
            return pm.getPackageInfo(ctx.getPackageName(), 0).versionName;
        } catch (Throwable e) {
            return "0.0.0";
        }
    }

    /** 比较三段式版本号：a > b 返回正数 */
    public static int cmpVer(String a, String b) {
        try {
            String[] x = a.replaceAll("[^0-9.]", "").split("\\.");
            String[] y = b.replaceAll("[^0-9.]", "").split("\\.");
            for (int i = 0; i < 4; i++) {
                int xi = 0, yi = 0;
                if (i < x.length && x[i].length() > 0) xi = Integer.parseInt(x[i]);
                if (i < y.length && y[i].length() > 0) yi = Integer.parseInt(y[i]);
                if (xi != yi) return xi - yi;
            }
        } catch (Throwable ignore) { }
        return 0;
    }

    private static byte[] readAll(InputStream in) throws Exception {
        try {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] b = new byte[8192];
            int n;
            while ((n = in.read(b)) > 0) bo.write(b, 0, n);
            return bo.toByteArray();
        } finally {
            try { in.close(); } catch (Throwable ignore) { }
        }
    }
}
