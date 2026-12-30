package com.xpeng.mengcong;

import android.content.Context;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PushbackInputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Enumeration;
import java.util.Locale;

/**
 * 车机上跑的一个小网页：手机连同一个 Wi-Fi，扫码打开，选视频/图片上传。
 * 只做上传，不做鉴权（家里/车里同一个网络内使用）。
 */
public class UploadServer {

    private static final String TAG = "MengCong";
    /** 单次上传上限：改成流式写盘后内存不随文件变大，只防磁盘被写爆 */
    private static final long MAX_UPLOAD = 400L * 1024L * 1024L;

    public interface Listener {
        void onUploaded(String fileName);
        /** /q 拍照自动生成完成，返回落进 my_pets 的 PNG 文件名 */
        void onAutoPet(String fileName);
    }

    private final File dir;
    /** /q 自动生成模式：原图先落这里，不污染 my_pets */
    private final File qSrcDir;
    private final int port;
    private final Listener listener;
    private final Context ctx;
    /** true = 从「加我的萌宠」进来，落 my_pets 且只收图片 */
    private final boolean petMode;
    private ServerSocket server;
    private volatile boolean running = false;
    /** 流式解析的结果提示：QUOTA = 自定义素材已到上限 */
    private String parseNote = null;

    public UploadServer(Context ctx, int port, Listener l) {
        this(ctx, port, l, "custom", false);
    }

    public UploadServer(Context ctx, int port, Listener l, String subDir, boolean petMode) {
        File d = new File(ctx.getFilesDir(), subDir);
        if (!d.exists()) d.mkdirs();
        File qd = new File(ctx.getFilesDir(), "qsrc");
        if (!qd.exists()) qd.mkdirs();
        this.qSrcDir = qd;
        this.dir = d;
        this.port = port;
        this.listener = l;
        this.ctx = ctx.getApplicationContext();
        this.petMode = petMode;
    }

    /** 最近一次启动失败的原因，界面拿它来提示；null 表示正常 */
    public volatile String lastError = null;

    public void start() {
        if (running) return;
        lastError = null;
        running = true;
        Thread t = new Thread(new Runnable() {
            @Override public void run() { loop(); }
        }, "upload-server");
        t.setDaemon(true);
        t.start();
    }

    public void stop() {
        running = false;
        try { if (server != null) server.close(); } catch (Throwable ignore) { }
        server = null;
    }

    private void loop() {
        // 先 bind 再监听：SO_REUSEADDR 必须在 bind 之前设，否则等于没设
        ServerSocket ss = null;
        for (int attempt = 0; attempt < 5 && running; attempt++) {
            try {
                ss = new ServerSocket();
                ss.setReuseAddress(true);
                ss.bind(new java.net.InetSocketAddress(port));
                break;
            } catch (Throwable e) {
                lastError = "端口 " + port + " 绑定失败：" + e;
                try { if (ss != null) ss.close(); } catch (Throwable ignore) { }
                ss = null;
                try { Thread.sleep(300); } catch (Throwable ignore) { }
            }
        }
        if (ss == null) {
            // 起不来就把状态复位，下次点还能再试，不会一次失败永久失效
            running = false;
            Log.w(TAG, "upload server 起不来: " + lastError);
            return;
        }
        server = ss;
        try {
            while (running) {
                Socket s = null;
                try {
                    s = server.accept();
                    s.setSoTimeout(30000);
                    handle(s);
                } catch (Throwable e) {
                    if (!running) break;
                } finally {
                    try { if (s != null) s.close(); } catch (Throwable ignore) { }
                }
            }
        } catch (Throwable e) {
            Log.w(TAG, "upload loop: " + e);
        } finally {
            running = false;
        }
    }

    private void handle(Socket s) throws Exception {
        InputStream in = s.getInputStream();
        ByteArrayOutputStream head = new ByteArrayOutputStream();
        int a = -1, b = -1, c = -1;
        while (true) {
            int ch = in.read();
            if (ch < 0) return;
            head.write(ch);
            if (a == '\r' && b == '\n' && c == '\r' && ch == '\n') break;
            a = b;
            b = c;
            c = ch;
            if (head.size() > 64 * 1024) return;
        }
        String text = new String(head.toByteArray(), "ISO-8859-1");
        String[] lines = text.split("\r\n");
        String reqLine = lines.length > 0 ? lines[0] : "";
        String path = "/";
        try {
            String[] seg = reqLine.split(" ");
            if (seg.length > 1 && seg[1].length() > 0) path = seg[1];
        } catch (Throwable ignore) { }
        // /q = 拍照自动生成 Q 版（车机本地算力）；其它路径=原样上传
        final boolean auto = path.startsWith("/q");
        int contentLength = 0;
        String ctype = "";
        for (int i = 1; i < lines.length; i++) {
            String ln = lines[i];
            int k = ln.indexOf(':');
            if (k <= 0) continue;
            String key = ln.substring(0, k).trim().toLowerCase(Locale.US);
            String val = ln.substring(k + 1).trim();
            if (key.equals("content-length")) {
                try { contentLength = Integer.parseInt(val); } catch (Throwable ignore) { }
            } else if (key.equals("content-type")) {
                ctype = val;
            }
        }

        if (reqLine.startsWith("GET") || reqLine.startsWith("HEAD")) {
            if (reqLine.contains("favicon")) {
                respond(s, 404, "text/plain; charset=utf-8", "no".getBytes("UTF-8"));
            } else if (reqLine.contains("/crash")) {
                // 把崩溃日志直接吐给手机浏览器，不用 adb 也能看
                String txt;
                try {
                    File f = CrashLog.file(ctx);
                    if (f.isFile() && f.length() > 0) {
                        java.io.FileInputStream fi = new java.io.FileInputStream(f);
                        java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                        byte[] buf = new byte[8192];
                        int r;
                        while ((r = fi.read(buf)) > 0) bo.write(buf, 0, r);
                        fi.close();
                        txt = new String(bo.toByteArray(), "UTF-8");
                    } else {
                        txt = "还没有崩溃日志，说明这次没崩。";
                    }
                } catch (Throwable e) {
                    txt = "读日志失败：" + e;
                }
                respond(s, 200, "text/plain; charset=utf-8", txt.getBytes("UTF-8"));
            } else if (path.startsWith("/frame")) {
                // 视频拿车机抽的第一帧当底片：手机不用下整段视频，拖位置也不卡
                serveFrame(s, queryOf(path, "name"));
            } else if (path.startsWith("/media")) {
                // 把素材本体吐给手机，调整页里拿它当预览底片
                serveMedia(s, queryOf(path, "name"));
            } else if (path.startsWith("/fit")) {
                // 画面适配页：拖位置、缩放，全屏与 2/3 分屏各存一套
                respond(s, 200, "text/html; charset=utf-8", pageFit(queryOf(path, "name")).getBytes("UTF-8"));
            } else {
                String page = auto ? PAGE_Q : (petMode ? PAGE_PET : pageMain());
                respond(s, 200, "text/html; charset=utf-8", page.getBytes("UTF-8"));
            }
            return;
        }
        if (!reqLine.startsWith("POST")) {
            respond(s, 405, "text/plain; charset=utf-8", "no".getBytes("UTF-8"));
            return;
        }
        if (contentLength <= 0 || contentLength > MAX_UPLOAD) {
            respond(s, 200, "text/html; charset=utf-8", result("没选到文件，或者文件太大", false).getBytes("UTF-8"));
            return;
        }
        String boundary = boundaryOf(ctype);
        // 调整页保存：小表单，不是文件
        if (path.startsWith("/fit")) {
            if (contentLength > 64 * 1024) {
                respond(s, 200, "application/json; charset=utf-8", "{\"ok\":0}".getBytes("UTF-8"));
                return;
            }
            byte[] body = new byte[contentLength];
            int got = 0;
            while (got < contentLength) {
                int r = in.read(body, got, contentLength - got);
                if (r < 0) break;
                got += r;
            }
            String form = new String(body, 0, got, "UTF-8");
            String nm = formOf(form, "name");
            String m = formOf(form, "m");
            boolean ok = nm != null && nm.length() > 0 && nm.indexOf('/') < 0
                    && (BgFit.M_FULL.equals(m) || BgFit.M_TWO3.equals(m));
            if (ok) {
                BgFit.save(ctx, nm, m, numOf(formOf(form, "z"), 1f),
                        numOf(formOf(form, "x"), 0f), numOf(formOf(form, "y"), 0f));
            }
            respond(s, 200, "application/json; charset=utf-8",
                    (ok ? "{\"ok\":1}" : "{\"ok\":0}").getBytes("UTF-8"));
            return;
        }
        String saved = null;
        if (boundary != null) {
            // 流式边收边写目标文件：不再 new byte[contentLength] 把整个上传体一次性读进堆
            try { saved = parseAndSaveStream(in, contentLength, boundary, auto); }
            catch (Throwable e) { Log.w(TAG, "parse: " + e); }
        }
        // 拍照自动生成：车机本地算力出图，直接落 my_pets，回车上就是一只新萌宠
        if (auto) {
            if (saved == null) {
                respond(s, 200, "text/html; charset=utf-8",
                        result("这张图没读到，换 png / jpg / webp 再试", false).getBytes("UTF-8"));
            } else {
                String gen = null;
                String extra = "";
                try {
                    gen = makeQLocal(saved);
                } catch (Throwable e) {
                    extra = "<br>本地生成出错：" + e;
                }
                if (gen == null) {
                    respond(s, 200, "text/html; charset=utf-8",
                            result("照片收到了，但没生成出来（可能没有人脸，或图太小）" + extra, false).getBytes("UTF-8"));
                } else {
                    if (listener != null) listener.onAutoPet(gen);
                    respond(s, 200, "text/html; charset=utf-8",
                            result("已在本机算好 Q 版：<br>" + gen
                                    + "<br>回车上「换宠」面板第二行最后一只就是它。", true).getBytes("UTF-8"));
                }
            }
            return;
        }
        String pageHtml;
        if (saved == null) {
            if ("QUOTA".equals(parseNote)) {
                pageHtml = result("自定义素材已经满 " + PetView.MAX_CUSTOM + " 个了，先回车上删掉几个再传", false);
            } else {
                pageHtml = result(petMode ? "这个文件类型不支持，换 png / jpg / webp" : "这个文件类型不支持，换 mp4 或 jpg/png", false);
            }
        } else if (!petMode) {
            // 自定义素材：传完直接进调整页，让用户自己把想露的画面拖进框里
            pageHtml = goFit(saved);
        } else {
            String low = saved.toLowerCase(Locale.US);
            boolean alpha = low.endsWith(".png") || low.endsWith(".webp");
            pageHtml = result("已收到：" + saved + "<br>回车上看看，「换宠」面板第二行最后一只就是它。"
                    + (alpha ? "" : "<br>照片没有透明底，会带一块方底；想要干净的 Q 版萌宠，把照片发给豆包出透明底 PNG 再传。"), true);
        }
        respond(s, 200, "text/html; charset=utf-8", pageHtml.getBytes("UTF-8"));
    }

    /** 传完跳调整页：网页里带 meta refresh，旧内核也能跳 */
    private static String goFit(String name) {
        String enc;
        try { enc = java.net.URLEncoder.encode(name, "UTF-8"); } catch (Throwable t) { enc = name; }
        return "<!doctype html><html><head><meta charset='utf-8'>"
                + "<meta name='viewport' content='width=device-width,initial-scale=1'>"
                + "<meta http-equiv='refresh' content='0;url=/fit?name=" + enc + "'>"
                + "</head><body style='font-family:-apple-system,sans-serif;text-align:center;"
                + "padding:40px 20px;color:#2b2440;background:#f4f2fa'>"
                + "传好了，正在打开调整画面…"
                + "<br><br><a href='/fit?name=" + enc + "' style='color:#7a6bd6;font-size:15px'>没跳过去就点这里</a>"
                + "</body></html>";
    }

    private static String boundaryOf(String ctype) {
        if (ctype == null) return null;
        int i = ctype.toLowerCase(Locale.US).indexOf("boundary=");
        if (i < 0) return null;
        String b = ctype.substring(i + 9).trim();
        if (b.startsWith("\"") && b.endsWith("\"") && b.length() > 1) b = b.substring(1, b.length() - 1);
        return b.length() == 0 ? null : b;
    }

    /** 只允许读前 limit 字节，避免把后续字节误当成本请求内容 */
    private static final class LimitedInputStream extends InputStream {
        private final InputStream in;
        private long left;
        LimitedInputStream(InputStream in, long limit) { this.in = in; this.left = limit; }
        @Override public int read() throws java.io.IOException {
            if (left <= 0) return -1;
            int b = in.read();
            if (b >= 0) left--;
            return b;
        }
        @Override public int read(byte[] b, int off, int len) throws java.io.IOException {
            if (left <= 0) return -1;
            if (len > left) len = (int) left;
            int n = in.read(b, off, len);
            if (n > 0) left -= n;
            return n;
        }
    }

    /** 读一行（到 \n，去掉 \r）；超过 8KB 截断，只用于 multipart 的边界行与头部 */
    private static String readLine(InputStream in) throws java.io.IOException {
        StringBuilder sb = new StringBuilder(64);
        int c = -1;
        while ((c = in.read()) >= 0) {
            if (c == '\n') break;
            if (c != '\r' && sb.length() < 8192) sb.append((char) c);
        }
        if (c < 0 && sb.length() == 0) return null;
        return sb.toString();
    }

    /** 吞掉剩余请求体（末尾边界或放弃的请求），不占内存 */
    private static void drain(InputStream in) {
        try {
            byte[] buf = new byte[8192];
            while (in.read(buf) >= 0) { /* discard */ }
        } catch (Throwable ignore) { }
    }

    private static boolean seekFirstBoundary(InputStream in, String boundary) throws java.io.IOException {
        String want = "--" + boundary;
        for (int i = 0; i < 64; i++) {
            String line = readLine(in);
            if (line == null) return false;
            if (line.equals(want)) return true;
            if (line.equals(want + "--")) return false;
        }
        return false;
    }

    /** pattern 之后：\r\n 表示还有下一个分片；-- 表示结束 */
    private static boolean nextPartOrEnd(PushbackInputStream pin) throws java.io.IOException {
        int c1 = pin.read();
        if (c1 < 0) return false;
        if (c1 == '-') { pin.read(); drain(pin); return false; }
        if (c1 == '\r') {
            int c2 = pin.read();
            if (c2 == '\n') return true;
        }
        return false;
    }

    private static int indexOfIn(byte[] data, byte[] pat, int len) {
        int max = len - pat.length;
        byte first = pat[0];
        for (int i = 0; i <= max; i++) {
            if (data[i] != first) continue;
            int j = 1;
            while (j < pat.length && data[i + j] == pat[j]) j++;
            if (j == pat.length) return i;
        }
        return -1;
    }

    /**
     * 把当前分片内容拷进 out（out 为 null 时只丢弃），直到碰到 \r\n--boundary。
     * 只保留 pattern 长度级别的尾巴做跨块匹配，无论文件多大内存都恒定。
     */
    private static boolean copyUntilBoundary(PushbackInputStream pin, byte[] pat, OutputStream out) throws java.io.IOException {
        byte[] work = new byte[64 * 1024 + pat.length];
        byte[] tail = new byte[pat.length];
        int tailLen = 0;
        while (true) {
            if (tailLen > 0) System.arraycopy(tail, 0, work, 0, tailLen);
            int n = pin.read(work, tailLen, 64 * 1024);
            if (n < 0) {
                if (out != null && tailLen > 0) out.write(tail, 0, tailLen);
                return false;
            }
            int total = tailLen + n;
            int found = indexOfIn(work, pat, total);
            if (found >= 0) {
                if (out != null && found > 0) out.write(work, 0, found);
                int after = found + pat.length;
                int rest = total - after;
                if (rest > 0) pin.unread(work, after, rest);
                return true;
            }
            int keep = Math.min(pat.length - 1, total);
            int emit = total - keep;
            if (out != null && emit > 0) out.write(work, 0, emit);
            if (keep > 0) System.arraycopy(work, emit, tail, 0, keep);
            tailLen = keep;
        }
    }

    private int countCustom() {
        try {
            File[] fs = dir.listFiles();
            if (fs == null) return 0;
            int c = 0;
            for (int i = 0; i < fs.length; i++) {
                if (fs[i].isFile() && (isVideo(fs[i].getName()) || isImage(fs[i].getName()))) c++;
            }
            return c;
        } catch (Throwable e) {
            return 0;
        }
    }

    /**
     * 流式 multipart 解析：从请求流里读第一个带文件名的分片，边读边写目标文件。
     * 以前是先把整个请求体读成 byte[contentLength]，手机传大视频会把堆直接撑爆。
     */
    private String parseAndSaveStream(InputStream rawIn, int contentLength, String boundary, boolean auto) throws Exception {
        parseNote = null;
        byte[] pat = ("\r\n--" + boundary).getBytes("ISO-8859-1");
        PushbackInputStream pin = new PushbackInputStream(new LimitedInputStream(rawIn, contentLength), 128 * 1024);
        if (!seekFirstBoundary(pin, boundary)) return null;
        while (true) {
            // 读分片头，直到空行
            StringBuilder hd = new StringBuilder();
            String line;
            while ((line = readLine(pin)) != null && line.length() > 0) {
                if (hd.length() < 8192) hd.append(line).append("\r\n");
            }
            if (line == null) { drain(pin); return null; }
            String headText = hd.toString();
            String lower = headText.toLowerCase(Locale.US);
            String name = null;
            int fi = lower.indexOf("filename=\"");
            if (fi >= 0) {
                int s2 = fi + 10;
                int e2 = headText.indexOf('"', s2);
                if (e2 > s2) name = headText.substring(s2, e2);
            }
            // 没文件名的普通字段：跳过内容，继续找下一个分片
            if (name == null || name.length() == 0) {
                if (!copyUntilBoundary(pin, pat, null)) { drain(pin); return null; }
                if (!nextPartOrEnd(pin)) return null;
                continue;
            }
            String ctype2 = "";
            int ci = lower.indexOf("content-type:");
            if (ci >= 0) {
                int e3 = lower.indexOf("\r\n", ci);
                ctype2 = headText.substring(ci + 13, e3 < 0 ? headText.length() : e3).trim().toLowerCase(Locale.US);
            }
            String ext = extOf(name);
            boolean video = isVideo(ext) || (!isImage(ext) && ctype2.startsWith("video/"));
            boolean image = isImage(ext) || (!isVideo(ext) && ctype2.startsWith("image/"));
            if (!isVideo(ext) && !isImage(ext)) ext = image ? ".jpg" : (video ? ".mp4" : "");
            if (ext.length() == 0) {
                if (!copyUntilBoundary(pin, pat, null)) { drain(pin); return null; }
                if (!nextPartOrEnd(pin)) return null;
                continue;
            }
            // 自定义素材数量封顶：PetView 的卡片槽位固定 24 个（含「＋」），超了会数组越界
            if (!auto && !petMode && countCustom() >= PetView.MAX_CUSTOM) {
                parseNote = "QUOTA";
                copyUntilBoundary(pin, pat, null);
                drain(pin);
                return null;
            }
            String base = name;
            int dot = base.lastIndexOf('.');
            if (dot > 0) base = base.substring(0, dot);
            base = base.replaceAll("[\\\\/:*?\"<>|\\s]+", "_");
            if (base.length() > 24) base = base.substring(0, 24);
            if (base.length() == 0) base = "素材";

            String save = System.currentTimeMillis() + "_" + base + ext;
            File target = auto ? qSrcDir : dir;
            File f = new File(target, save);
            FileOutputStream fo = null;
            boolean matched = false;
            try {
                fo = new FileOutputStream(f);
                matched = copyUntilBoundary(pin, pat, fo);
                fo.flush();
            } finally {
                try { if (fo != null) fo.close(); } catch (Throwable ignore) { }
                if (!matched) { try { f.delete(); } catch (Throwable ignore) { } }
            }
            if (!matched) { drain(pin); return null; }
            drain(pin);   // 把末尾边界等读干净，再回响应
            // 自动生成模式不走「手动上传」那套回调，生成完再通知
            if (!auto && listener != null) listener.onUploaded(save);
            return save;
        }
    }

    /**
     * 车机本地算力生成 Q 版：抠主体 → 萌化 → 透明底 PNG 落 my_pets。
     * 全程不联网、不调云端，只吃本机 CPU。
     */
    private String makeQLocal(String srcName) {
        File src = new File(qSrcDir, srcName);
        if (!src.isFile()) return null;
        try {
            android.graphics.BitmapFactory.Options ob = new android.graphics.BitmapFactory.Options();
            ob.inJustDecodeBounds = true;
            android.graphics.BitmapFactory.decodeFile(src.getAbsolutePath(), ob);
            if (ob.outWidth <= 0 || ob.outHeight <= 0) return null;
            int sample = 1;
            while (Math.max(ob.outWidth, ob.outHeight) / sample > 1400) sample *= 2;
            android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
            o.inPreferredConfig = android.graphics.Bitmap.Config.ARGB_8888;
            o.inSampleSize = sample;
            android.graphics.Bitmap bm = android.graphics.BitmapFactory.decodeFile(src.getAbsolutePath(), o);
            if (bm == null) return null;

            long t0 = System.currentTimeMillis();
            QPetStudio.Result r = QPetStudio.make(bm);
            bm.recycle();
            if (r == null) return null;

            File pets = new File(ctx.getFilesDir(), "my_pets");
            if (!pets.exists()) pets.mkdirs();
            String name = "pet_" + System.currentTimeMillis() + "_Q版.png";
            File dst = new File(pets, name);
            FileOutputStream fo = new FileOutputStream(dst);
            try {
                // 用透明底那张当萌宠，紫底贴纸版只做留档
                r.cutout.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, fo);
                fo.flush();
            } finally {
                try { fo.close(); } catch (Throwable ignore) { }
            }
            Log.i(TAG, "本地生成 " + r.w + "x" + r.h + " 耗时 " + (System.currentTimeMillis() - t0) + "ms -> " + name);
            try { src.delete(); } catch (Throwable ignore) { }
            return name;
        } catch (Throwable e) {
            Log.w(TAG, "makeQLocal: " + e);
            return null;
        }
    }

    private static String extOf(String name) {
        int dot = name.lastIndexOf('.');
        if (dot < 0) return "";
        return name.substring(dot).toLowerCase(Locale.US);
    }

    public static boolean isVideo(String name) {
        String e = extOf(name);
        return e.equals(".mp4") || e.equals(".m4v") || e.equals(".mkv") || e.equals(".mov") || e.equals(".webm");
    }

    public static boolean isImage(String name) {
        String e = extOf(name);
        return e.equals(".jpg") || e.equals(".jpeg") || e.equals(".png") || e.equals(".webp") || e.equals(".bmp");
    }

    /**
     * 手机端调整页：托着一张素材拖动位置 + 缩放，全屏 / 2/3 分屏两档分开存。
     * 一档都没设过就是铺满居中，跟以前的观感一样。
     */
    private String pageFit(String name) {
        String nm = (name == null) ? "" : name;
        boolean ok = nm.length() > 0 && nm.indexOf('/') < 0 && nm.indexOf("..") < 0
                && new File(dir, nm).isFile();
        if (!ok) return result("没找到这个素材，回车上重新点一次上传", false);
        boolean vid = isVideo(nm);
        float[] fu = BgFit.read(ctx, nm, BgFit.M_FULL);
        float[] tw = BgFit.read(ctx, nm, BgFit.M_TWO3);
        String init = "{\"full\":[" + fmt(fu[0]) + "," + fmt(fu[1]) + "," + fmt(fu[2]) + "],"
                + "\"two3\":[" + fmt(tw[0]) + "," + fmt(tw[1]) + "," + fmt(tw[2]) + "]}";
        StringBuilder h = new StringBuilder(6144);
        h.append("<!doctype html><html lang='zh'><head><meta charset='utf-8'>")
                .append("<meta name='viewport' content='width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no'>")
                .append("<title>调整画面位置</title><style>")
                .append("*{box-sizing:border-box;-webkit-tap-highlight-color:transparent}")
                .append("body{margin:0;background:#f4f2fa;color:#2b2440;padding:14px 14px 20px;")
                .append("font-family:-apple-system,'PingFang SC','Microsoft YaHei',sans-serif}")
                .append("h1{font-size:17px;margin:2px 0 3px;text-align:center}")
                .append(".sub{font-size:12px;color:#8b83a3;text-align:center;margin-bottom:11px}")
                .append(".file{display:flex;align-items:center;gap:8px;background:#fff;border-radius:11px;")
                .append("padding:7px 10px;box-shadow:0 1px 4px rgba(60,40,90,.07);margin-bottom:9px}")
                .append(".fname{font-size:12px;flex:1;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}")
                .append(".badge{font-size:10px;color:#6b58d0;background:#efe9ff;border-radius:9px;padding:2px 7px}")
                .append(".tabs{display:flex;gap:8px;margin-bottom:11px}")
                .append(".tab{flex:1;text-align:center;font-size:13px;padding:9px 0;border-radius:11px;")
                .append("border:1.5px solid #ded6ff;color:#5c50a8;background:#fff}")
                .append(".tab.on{background:#7a6bd6;color:#fff;border-color:#7a6bd6;font-weight:700}")
                .append(".stagebox{display:flex;justify-content:center}")
                .append(".stage{position:relative;overflow:hidden;border-radius:14px;background:#0f0d16;")
                .append("border:1.5px solid #d9d1f5;touch-action:none}")
                .append("#layer{position:absolute;left:0;top:0;will-change:left,top}")
                .append("#layer img,#layer video{display:block;width:100%;height:100%}")
                .append(".grid{position:absolute;left:0;top:0;right:0;bottom:0;pointer-events:none;")
                .append("background-image:linear-gradient(rgba(255,255,255,.13) 1px,transparent 1px),")
                .append("linear-gradient(90deg,rgba(255,255,255,.13) 1px,transparent 1px);")
                .append("background-size:33.33% 33.33%}")
                .append(".crop{position:absolute;left:7px;top:7px;right:7px;bottom:7px;pointer-events:none;")
                .append("border:1.5px dashed rgba(255,255,255,.45);border-radius:8px}")
                .append(".tip{font-size:11.5px;color:#8b83a3;text-align:center;margin:9px 0 0}")
                .append(".row{display:flex;align-items:center;gap:9px;background:#fff;border-radius:11px;")
                .append("padding:9px 12px;box-shadow:0 1px 4px rgba(60,40,90,.07);margin-top:9px}")
                .append(".k{font-size:12.5px;color:#4a4166;width:30px}")
                .append(".v{font-size:12px;color:#7a6bd6;width:44px;text-align:right}")
                .append("input[type=range]{flex:1;accent-color:#7a6bd6}")
                .append(".acts{display:flex;gap:10px;margin-top:13px}")
                .append(".btn{flex:1;text-align:center;font-size:15px;padding:13px 0;border-radius:12px;font-weight:600}")
                .append(".ghost{background:#fff;color:#5c50a8;border:1.5px solid #ded6ff}")
                .append(".main{background:#7a6bd6;color:#fff}")
                .append(".note{font-size:11px;color:#8b83a3;text-align:center;margin-top:9px;line-height:1.6}")
                .append(".done{display:none;background:#fff;border-radius:12px;padding:16px;margin-top:12px;")
                .append("text-align:center;font-size:13.5px;color:#3a8f5e}")
                .append("</style></head><body>")
                .append("<h1>调整画面位置</h1>")
                .append("<div class='sub'>横的竖的都能用，把想露的地方拖进框里</div>")
                .append("<div class='file'><div class='fname'>").append(esc(nm)).append("</div>")
                .append("<div class='badge'>").append(vid ? "视频" : "图片").append("</div></div>")
                .append("<div class='tabs'><div class='tab on' data-m='full'>全屏</div>")
                .append("<div class='tab' data-m='two3'>2/3 分屏</div></div>")
                .append("<div class='stagebox'><div class='stage' id='stage'>")
                .append("<div id='layer'></div><div class='grid'></div><div class='crop'></div></div></div>")
                .append("<div class='tip' id='tip'>").append(vid
                        ? "底片取视频第一帧，位置调好后车上放的是完整视频"
                        : "在框里拖动 · 下面滑杆缩放").append("</div>")
                .append("<div class='row'><div class='k'>缩放</div>")
                .append("<input id='zoom' type='range' min='100' max='250' value='100'>")
                .append("<div class='v' id='zm'>100%</div></div>")
                .append("<div class='acts'><div class='btn ghost' id='reset'>居中</div>")
                .append("<div class='btn main' id='save'>保存这一档</div></div>")
                .append("<div class='note'>全屏和 2/3 分屏各存各的，互不影响；1/3 分屏只显示萌宠，不用管</div>")
                .append("<div class='done' id='done'>已保存 ✓<br>回车上把背景面板关掉，就能看到新位置</div>")
                .append("<script>")
                .append("var NAME=").append(jsonStr(nm)).append(",ISVID=").append(vid ? "1" : "0")
                .append(",INIT=").append(init).append(";")
                .append("var MODE='full',P={full:INIT.full.slice(),two3:INIT.two3.slice()};")
                .append("var bw=0,bh=0,vw=0,vh=0;")
                .append("var stage=document.getElementById('stage'),layer=document.getElementById('layer');")
                .append("var tabs=document.getElementsByClassName('tab');")
                .append("function clamp(v,a,b){return v<a?a:(v>b?b:v)}")
                .append("function sizeStage(){")
                .append("var ratio=(MODE==='full')?2:(4/3);")
                .append("var maxW=Math.min(window.innerWidth-52,380),maxH=window.innerHeight*0.44;")
                .append("var w=maxW,h=w/ratio;")
                .append("if(h>maxH){h=maxH;w=h*ratio}")
                .append("vw=Math.round(w);vh=Math.round(h);")
                .append("stage.style.width=vw+'px';stage.style.height=vh+'px';}")
                .append("function layout(){")
                .append("if(!bw||!bh||!vw)return;")
                .append("var p=P[MODE],s0=Math.max(vw/bw,vh/bh);")
                .append("var w=bw*s0*p[0],h=bh*s0*p[0];")
                .append("layer.style.width=w+'px';layer.style.height=h+'px';")
                .append("layer.style.left=((-(w-vw)*(1+p[1])/2))+'px';")
                .append("layer.style.top=((-(h-vh)*(1+p[2])/2))+'px';")
                .append("document.getElementById('zoom').value=Math.round(p[0]*100);")
                .append("document.getElementById('zm').innerHTML=Math.round(p[0]*100)+'%';}")
                .append("var drag=null;")
                .append("stage.addEventListener('pointerdown',function(e){")
                .append("drag={x:e.clientX,y:e.clientY};")
                .append("try{stage.setPointerCapture(e.pointerId)}catch(x){}")
                .append("e.preventDefault()});")
                .append("stage.addEventListener('pointermove',function(e){")
                .append("if(!drag)return;")
                .append("var p=P[MODE],s0=Math.max(vw/bw,vh/bh);")
                .append("var w=bw*s0*p[0],h=bh*s0*p[0];")
                .append("var dx=e.clientX-drag.x,dy=e.clientY-drag.y;")
                .append("drag.x=e.clientX;drag.y=e.clientY;")
                .append("if(w>vw+0.5)p[1]=clamp(p[1]+2*dx/(w-vw),-1,1);")
                .append("if(h>vh+0.5)p[2]=clamp(p[2]+2*dy/(h-vh),-1,1);")
                .append("layout();});")
                .append("function endDrag(){drag=null}")
                .append("stage.addEventListener('pointerup',endDrag);")
                .append("stage.addEventListener('pointercancel',endDrag);")
                .append("document.getElementById('zoom').addEventListener('input',function(){")
                .append("P[MODE][0]=this.value/100;layout()});")
                .append("document.getElementById('reset').addEventListener('click',function(){")
                .append("P[MODE][0]=1;P[MODE][1]=0;P[MODE][2]=0;layout()});")
                .append("function post(mode,cb){")
                .append("var p=P[mode];")
                .append("var body='name='+encodeURIComponent(NAME)+'&m='+mode")
                .append("+'&z='+p[0].toFixed(3)+'&x='+p[1].toFixed(3)+'&y='+p[2].toFixed(3);")
                .append("var xhr=new XMLHttpRequest();")
                .append("xhr.open('POST','/fit',true);")
                .append("xhr.setRequestHeader('Content-Type','application/x-www-form-urlencoded');")
                .append("xhr.onreadystatechange=function(){if(xhr.readyState===4&&cb)cb(xhr.responseText||'')};")
                .append("xhr.send(body);}")
                .append("for(var i=0;i<tabs.length;i++){tabs[i].addEventListener('click',function(){")
                .append("var m=this.getAttribute('data-m');if(m===MODE)return;")
                .append("post(MODE);MODE=m;")
                .append("for(var j=0;j<tabs.length;j++)tabs[j].className=(tabs[j]===this)?'tab on':'tab';")
                .append("sizeStage();layout();});}")
                .append("document.getElementById('save').addEventListener('click',function(){")
                .append("post(MODE,function(){document.getElementById('done').style.display='block'})});")
                .append("var SRC=(ISVID?'/frame?name=':'/media?name=')+encodeURIComponent(NAME);")
                .append("var im=new Image();")
                .append("im.onload=function(){bw=im.naturalWidth;bh=im.naturalHeight;layout()};")
                .append("im.onerror=function(){document.getElementById('tip').innerHTML='底片没读出来，回车上换一张再试'};")
                .append("im.src=SRC;layer.appendChild(im);")
                .append("sizeStage();")
                .append("</script></body></html>");
        return h.toString();
    }

    /** 吐素材本体给手机预览用；这里不做 Range，整份发送 */
    private void serveMedia(Socket s, String name) throws Exception {
        File f = null;
        if (name != null && name.length() > 0 && name.indexOf('/') < 0 && name.indexOf("..") < 0) {
            f = new File(dir, name);
        }
        if (f == null || !f.isFile() || f.length() <= 0 || f.length() > 150L * 1024 * 1024) {
            respond(s, 404, "text/plain; charset=utf-8", "no".getBytes("UTF-8"));
            return;
        }
        String low = name.toLowerCase(Locale.US);
        String ct = isVideo(name) ? "video/mp4"
                : low.endsWith(".png") ? "image/png"
                : low.endsWith(".webp") ? "image/webp"
                : low.endsWith(".bmp") ? "image/bmp"
                : "image/jpeg";
        byte[] buf = new byte[(int) f.length()];
        java.io.FileInputStream fi = new java.io.FileInputStream(f);
        int got = 0;
        while (got < buf.length) {
            int r = fi.read(buf, got, buf.length - got);
            if (r < 0) break;
            got += r;
        }
        fi.close();
        byte[] out = buf;
        if (got != buf.length) {
            out = new byte[got];
            System.arraycopy(buf, 0, out, 0, got);
        }
        respond(s, 200, ct, out);
    }

    /** 素材底片：视频抽一帧、图片缩一下，统一回 JPEG，手机端不用下整段视频 */
    private void serveFrame(Socket s, String name) throws Exception {
        File f = null;
        if (name != null && name.length() > 0 && name.indexOf('/') < 0 && name.indexOf("..") < 0) {
            f = new File(dir, name);
        }
        if (f == null || !f.isFile()) {
            respond(s, 404, "text/plain; charset=utf-8", "no".getBytes("UTF-8"));
            return;
        }
        android.graphics.Bitmap bm = null;
        try {
            if (isVideo(name)) {
                android.media.MediaMetadataRetriever mr = new android.media.MediaMetadataRetriever();
                try {
                    mr.setDataSource(f.getAbsolutePath());
                    // 跳过开头黑场：取 0.3 秒处的同步帧
                    bm = mr.getFrameAtTime(300000, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
                    if (bm == null) bm = mr.getFrameAtTime(0);
                } finally {
                    try { mr.release(); } catch (Throwable ignore) { }
                }
            } else {
                android.graphics.BitmapFactory.Options ob = new android.graphics.BitmapFactory.Options();
                ob.inJustDecodeBounds = true;
                android.graphics.BitmapFactory.decodeFile(f.getAbsolutePath(), ob);
                int sample = 1;
                while (ob.outWidth > 0 && Math.max(ob.outWidth, ob.outHeight) / sample > 1280) sample *= 2;
                android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
                o.inSampleSize = sample;
                bm = android.graphics.BitmapFactory.decodeFile(f.getAbsolutePath(), o);
            }
        } catch (Throwable e) {
            Log.w(TAG, "frame: " + e);
            bm = null;
        }
        if (bm == null) {
            respond(s, 404, "text/plain; charset=utf-8", "no".getBytes("UTF-8"));
            return;
        }
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        bm.compress(android.graphics.Bitmap.CompressFormat.JPEG, 88, bo);
        bm.recycle();
        respond(s, 200, "image/jpeg", bo.toByteArray());
    }

    private static String queryOf(String path, String key) {
        int q = path.indexOf('?');
        if (q < 0) return null;
        return formOf(path.substring(q + 1), key);
    }

    private static String formOf(String s, String key) {
        if (s == null) return null;
        String[] kv = s.split("&");
        for (int i = 0; i < kv.length; i++) {
            int e = kv[i].indexOf('=');
            if (e <= 0) continue;
            if (!kv[i].substring(0, e).equals(key)) continue;
            String v = kv[i].substring(e + 1);
            try { return java.net.URLDecoder.decode(v, "UTF-8"); } catch (Throwable ignore) { return v; }
        }
        return null;
    }

    private static float numOf(String v, float def) {
        if (v == null) return def;
        try { return Float.parseFloat(v.trim()); } catch (Throwable ignore) { return def; }
    }

    private static String fmt(float v) {
        return String.format(Locale.US, "%.3f", v);
    }

    private static String esc(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    /** 文件名塞进 JS 用：包成双引号字面量，转义引号和反斜杠 */
    private static String jsonStr(String s) {
        StringBuilder b = new StringBuilder("\"");
        if (s != null) {
            for (int i = 0; i < s.length(); i++) {
                char ch = s.charAt(i);
                if (ch == '"' || ch == '\\') b.append('\\').append(ch);
                else if (ch < 0x20) b.append(' ');
                else b.append(ch);
            }
        }
        return b.append('"').toString();
    }

    private void respond(Socket s, int code, String ctype, byte[] body) throws Exception {
        OutputStream o = s.getOutputStream();
        String h = "HTTP/1.1 " + code + " " + (code == 200 ? "OK" : "ERR") + "\r\n"
                + "Content-Type: " + ctype + "\r\n"
                + "Content-Length: " + body.length + "\r\n"
                + "Cache-Control: no-store\r\n"
                + "Connection: close\r\n\r\n";
        o.write(h.getBytes("ISO-8859-1"));
        o.write(body);
        o.flush();
    }

    private static int indexOf(byte[] data, byte[] pat, int from) {
        if (pat.length == 0) return -1;
        outer:
        for (int i = Math.max(0, from); i <= data.length - pat.length; i++) {
            for (int j = 0; j < pat.length; j++) {
                if (data[i + j] != pat[j]) continue outer;
            }
            return i;
        }
        return -1;
    }

    /** 车机的局域网 IP，找不到返回 null；优先「车机连着别人 Wi-Fi」的那个 */
    public static String localIp() {
        java.util.List<String> l = localIps(null);
        return l.isEmpty() ? null : l.get(0);
    }

    /** 合法的局域网地址（172 只认 172.16–172.31，172.168.x 这种是错的） */
    public static boolean isLanIp(String ip) {
        if (ip == null) return false;
        if (ip.startsWith("192.168.") || ip.startsWith("10.")) return true;
        if (ip.startsWith("172.")) {
            String[] p = ip.split("\\.");
            if (p.length == 4) {
                try {
                    int s = Integer.parseInt(p[1]);
                    return s >= 16 && s <= 31;
                } catch (Throwable ignore) { }
            }
        }
        return false;
    }

    /**
     * 只返回「车机作为客户端连着的 Wi-Fi」的地址（wlan 的 STA 地址）。
     * 车机自己开的热点（ap0/softap）、p2p、蜂窝、虚拟网卡一律不返回 ——
     * 手机上扫到那些地址根本连不上，不如不给。
     */
    public static java.util.List<String> localIps() {
        return localIps(null);
    }

    public static java.util.List<String> localIps(Context ctx) {
        java.util.List<String> out = new java.util.ArrayList<String>();

        // 1) 活动网络是 Wi-Fi（车机连热点 / 连路由器）时，这个地址最可靠
        if (ctx != null) {
            try {
                android.net.ConnectivityManager cm = (android.net.ConnectivityManager)
                        ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
                android.net.Network n = cm.getActiveNetwork();
                android.net.NetworkCapabilities nc = cm.getNetworkCapabilities(n);
                if (nc != null && nc.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI)) {
                    android.net.LinkProperties lp = cm.getLinkProperties(n);
                    if (lp != null) {
                        for (android.net.LinkAddress la : lp.getLinkAddresses()) {
                            InetAddress a = la.getAddress();
                            if (a instanceof Inet4Address && !a.isLoopbackAddress()) {
                                String ip = a.getHostAddress();
                                if (isLanIp(ip) && !out.contains(ip)) out.add(ip);
                            }
                        }
                    }
                }
            } catch (Throwable ignore) { }
        }

        // 2) 兜底：只认 wlan* 网卡；ap0 / softap / swlan / p2p / 蜂窝 / 虚拟网卡全部跳过
        try {
            Enumeration<NetworkInterface> ifs = NetworkInterface.getNetworkInterfaces();
            while (ifs != null && ifs.hasMoreElements()) {
                NetworkInterface ni = ifs.nextElement();
                if (!ni.isUp() || ni.isLoopback()) continue;
                String nm = ni.getName() == null ? "" : ni.getName().toLowerCase(Locale.US);
                if (!nm.startsWith("wlan")) continue;
                Enumeration<InetAddress> as = ni.getInetAddresses();
                while (as.hasMoreElements()) {
                    InetAddress ad = as.nextElement();
                    if (ad instanceof Inet4Address && !ad.isLoopbackAddress() && !ad.isLinkLocalAddress()) {
                        String ip = ad.getHostAddress();
                        if (isLanIp(ip) && !out.contains(ip)) out.add(ip);
                    }
                }
            }
        } catch (Throwable ignore) { }

        return out;
    }

    public static String result(String msg, boolean ok) {
        return "<!doctype html><html lang=\"zh\"><head><meta charset=\"utf-8\">"
                + "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">"
                + "<title>萌宠 · 上传</title><style>"
                + "body{font-family:-apple-system,'PingFang SC',sans-serif;background:#f4f2fa;margin:0;padding:24px;color:#2b2440}"
                + ".c{background:#fff;border-radius:16px;padding:20px;box-shadow:0 2px 10px rgba(60,40,90,.08)}"
                + "h1{font-size:19px;margin:0 0 10px}p{font-size:14px;color:#6f6885;line-height:1.6}"
                + "a{display:block;margin-top:16px;text-align:center;padding:14px;border-radius:12px;"
                + "background:#7a6bd6;color:#fff;text-decoration:none;font-size:16px}</style></head><body>"
                + "<div class=\"c\"><h1>" + (ok ? "上传成功" : "没有成功") + "</h1><p>" + msg + "</p>"
                + "<a href=\"/\">再传一个</a></div></body></html>";
    }

    public static final String PAGE = "<!doctype html><html lang=\"zh\"><head><meta charset=\"utf-8\">"
            + "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">"
            + "<title>萌宠 · 上传背景</title><style>"
            + "body{font-family:-apple-system,'PingFang SC',sans-serif;background:#f4f2fa;margin:0;padding:18px;color:#2b2440}"
            + "h1{font-size:20px;margin:4px 0 14px}"
            + ".c{background:#fff;border-radius:16px;padding:16px;box-shadow:0 2px 10px rgba(60,40,90,.08);margin-bottom:14px}"
            + "input[type=file]{width:100%;font-size:15px;padding:6px 0}"
            + "button{margin-top:14px;width:100%;padding:15px;border:0;border-radius:12px;"
            + "background:#7a6bd6;color:#fff;font-size:17px}"
            + "p{font-size:13px;color:#6f6885;line-height:1.7;margin:12px 0 0}</style></head><body>"
            + "<h1>给车机加素材</h1>"
            + "<div class=\"c\"><form method=\"post\" action=\"/upload\" enctype=\"multipart/form-data\">"
            + "<input type=\"file\" name=\"f\" accept=\"video/*,image/*\" required>"
            + "<button type=\"submit\">上传</button></form>"
            + "<p>背景：视频用 mp4（H.264 最稳），图片 jpg / png。<br>"
            + "加萌宠：传<strong>透明底的 PNG</strong>，传完回去换宠面板最后就多一只。<br>"
            + "照片（jpg 等不透明图）只当素材存着，不会变成萌宠。</p></div>"
            + "<p>传好后手机上会让你拖一下画面位置，拖完点保存即可。</p>"
            + "<div id='fitlist'></div>"
            + "</body></html>";

    /** 上传首页：尾部塞一份「已传素材 → 调位置」清单，旧素材也能改位置 */
    private String pageMain() {
        return PAGE.replace("<div id='fitlist'></div>", fitListHtml());
    }

    private String fitListHtml() {
        File[] fs = dir.listFiles();
        if (fs == null || fs.length == 0) return "";
        java.util.ArrayList<File> list = new java.util.ArrayList<File>();
        for (int i = 0; i < fs.length; i++) {
            String nm = fs[i].getName();
            if (fs[i].isFile() && (isVideo(nm) || isImage(nm))) list.add(fs[i]);
        }
        if (list.isEmpty()) return "";
        java.util.Collections.sort(list, new java.util.Comparator<File>() {
            @Override public int compare(File a, File b) { return b.getName().compareTo(a.getName()); }
        });
        StringBuilder h = new StringBuilder();
        h.append("<div style=\"background:#fff;border-radius:16px;padding:14px 16px;")
                .append("box-shadow:0 2px 10px rgba(60,40,90,.08);margin-bottom:14px\">")
                .append("<div style=\"font-size:14px;font-weight:700;margin-bottom:4px\">已传的素材</div>")
                .append("<div style=\"font-size:12px;color:#8b83a3;margin-bottom:6px\">点「调位置」可以重新拖一遍</div>");
        for (int i = 0; i < list.size(); i++) {
            String nm = list.get(i).getName();
            String enc;
            try { enc = java.net.URLEncoder.encode(nm, "UTF-8"); } catch (Throwable t) { enc = nm; }
            String show = nm;
            int us = show.indexOf('_');
            if (us > 0) show = show.substring(us + 1);
            h.append("<div style=\"display:flex;align-items:center;gap:8px;padding:8px 0;border-top:1px solid #f0edf9\">")
                    .append("<div style=\"flex:1;font-size:13px;overflow:hidden;text-overflow:ellipsis;white-space:nowrap\">")
                    .append(esc(show)).append("</div>")
                    .append("<a href=\"/fit?name=").append(enc).append("\" style=\"font-size:13px;color:#fff;")
                    .append("background:#7a6bd6;padding:7px 12px;border-radius:9px;text-decoration:none;white-space:nowrap\">")
                    .append("调位置</a></div>");
        }
        h.append("</div>");
        return h.toString();
    }

    /** 「拍照自动生成 Q 版」专用页：传普通照片，车机本地算力直接出图 */
    public static final String PAGE_Q = "<!doctype html><html lang=\"zh\"><head><meta charset=\"utf-8\">"
            + "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">"
            + "<title>拍照生成 Q 版萌宠</title><style>"
            + "body{font-family:-apple-system,'PingFang SC',sans-serif;background:#f4f2fa;margin:0;padding:18px;color:#2b2440}"
            + "h1{font-size:20px;margin:4px 0 6px}"
            + ".c{background:#fff;border-radius:16px;padding:16px;box-shadow:0 2px 10px rgba(60,40,90,.08);margin-bottom:14px}"
            + ".tag{display:inline-block;background:#efe9ff;color:#6b58d0;font-size:12px;padding:4px 10px;border-radius:20px}"
            + "input[type=file]{width:100%;font-size:15px;padding:6px 0}"
            + "button{margin-top:14px;width:100%;padding:15px;border:0;border-radius:12px;"
            + "background:#7a6bd6;color:#fff;font-size:17px}"
            + "p{font-size:13px;color:#6f6885;line-height:1.7;margin:12px 0 0}"
            + "</style></head><body>"
            + "<h1>拍照生成 Q 版萌宠</h1><p class=\"tag\">车机本地算力 · 不联网 · 不上传云端</p>"
            + "<div class=\"c\"><form id=\"qf\" method=\"post\" action=\"/q\" enctype=\"multipart/form-data\">"
            + "<input type=\"file\" name=\"f\" accept=\"image/*\" required>"
            + "<button type=\"submit\">生成我的 Q 版</button></form>"
            + "<p>传一张<strong>正脸、光线清楚</strong>的照片就行：车机本地抠出人物、磨皮、加贴纸边，"
            + "约 1~2 秒出图，生成好之后「换宠」面板第二行最后一只就是它。</p></div>"
            + "<p style=\"text-align:center\"><a href=\"/\" style=\"color:#7a6bd6\">我想自己传透明底 PNG</a></p>"
            + "</body></html>";

    /** 「加我的萌宠」专用的上传页：只收图片，直接落 my_pets */
    public static final String PAGE_PET = "<!doctype html><html lang=\"zh\"><head><meta charset=\"utf-8\">"
            + "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">"
            + "<title>加我的萌宠</title><style>"
            + "body{font-family:-apple-system,'PingFang SC',sans-serif;background:#f4f2fa;margin:0;padding:18px;color:#2b2440}"
            + "h1{font-size:20px;margin:4px 0 14px}"
            + ".c{background:#fff;border-radius:16px;padding:16px;box-shadow:0 2px 10px rgba(60,40,90,.08);margin-bottom:14px}"
            + "input[type=file]{width:100%;font-size:15px;padding:6px 0}"
            + "button{margin-top:14px;width:100%;padding:15px;border:0;border-radius:12px;"
            + "background:#7a6bd6;color:#fff;font-size:17px}"
            + "p{font-size:13px;color:#6f6885;line-height:1.7;margin:12px 0 0}</style></head><body>"
            + "<h1>加我的萌宠</h1>"
            + "<div class=\"c\"><form method=\"post\" action=\"/upload\" enctype=\"multipart/form-data\">"
            + "<input type=\"file\" name=\"f\" accept=\"image/*\" required>"
            + "<button type=\"submit\">上传变成萌宠</button></form>"
            + "<p>最好传<strong>透明底的 PNG</strong>（豆包生成的 Q 版图就是），传完车机「换宠」面板第二行最后一只就是它。<br>"
            + "传普通照片也能加进去，但会带一块方形底，不算好看。</p></div>"
            + "<p style=\"text-align:center\"><a href=\"/crash\" style=\"color:#7a6bd6\">看崩溃日志</a></p>"
            + "</body></html>";
}
