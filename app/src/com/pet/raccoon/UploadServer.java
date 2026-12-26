package com.xpeng.mengcong;

import android.content.Context;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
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
    private static final byte[] CRLF2 = {'\r', '\n', '\r', '\n'};

    public interface Listener {
        void onUploaded(String fileName);
    }

    private final File dir;
    private final int port;
    private final Listener listener;
    private final Context ctx;
    /** true = 从「加我的萌宠」进来，落 my_pets 且只收图片 */
    private final boolean petMode;
    private ServerSocket server;
    private volatile boolean running = false;

    public UploadServer(Context ctx, int port, Listener l) {
        this(ctx, port, l, "custom", false);
    }

    public UploadServer(Context ctx, int port, Listener l, String subDir, boolean petMode) {
        File d = new File(ctx.getFilesDir(), subDir);
        if (!d.exists()) d.mkdirs();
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
            } else {
                respond(s, 200, "text/html; charset=utf-8", (petMode ? PAGE_PET : PAGE).getBytes("UTF-8"));
            }
            return;
        }
        if (!reqLine.startsWith("POST")) {
            respond(s, 405, "text/plain; charset=utf-8", "no".getBytes("UTF-8"));
            return;
        }
        if (contentLength <= 0 || contentLength > 400 * 1024 * 1024) {
            respond(s, 200, "text/html; charset=utf-8", result("没选到文件，或者文件太大", false).getBytes("UTF-8"));
            return;
        }
        byte[] body = new byte[contentLength];
        int got = 0;
        while (got < contentLength) {
            int r = in.read(body, got, contentLength - got);
            if (r < 0) break;
            got += r;
        }
        String boundary = boundaryOf(ctype);
        String saved = null;
        if (boundary != null) {
            try { saved = parseAndSave(body, boundary); } catch (Throwable e) { Log.w(TAG, "parse: " + e); }
        }
        String pageHtml;
        if (saved == null) {
            pageHtml = result(petMode ? "这个文件类型不支持，换 png / jpg / webp" : "这个文件类型不支持，换 mp4 或 jpg/png", false);
        } else {
            String low = saved.toLowerCase(Locale.US);
            boolean alpha = low.endsWith(".png") || low.endsWith(".webp");
            pageHtml = result(petMode
                    ? "已收到：" + saved + "<br>回车上看看，「换宠」面板第二行最后一只就是它。"
                      + (alpha ? "" : "<br>照片没有透明底，会带一块方底；想要干净的 Q 版萌宠，把照片发给豆包出透明底 PNG 再传。")
                    : "已保存：" + saved + "<br>回车上「自定义背景」里就能选到它了。", true);
        }
        respond(s, 200, "text/html; charset=utf-8", pageHtml.getBytes("UTF-8"));
    }

    private static String boundaryOf(String ctype) {
        if (ctype == null) return null;
        int i = ctype.toLowerCase(Locale.US).indexOf("boundary=");
        if (i < 0) return null;
        String b = ctype.substring(i + 9).trim();
        if (b.startsWith("\"") && b.endsWith("\"") && b.length() > 1) b = b.substring(1, b.length() - 1);
        return b.length() == 0 ? null : b;
    }

    /** 从 multipart 里取第一个带文件名的分片存下来 */
    private String parseAndSave(byte[] body, String boundary) throws Exception {
        byte[] sep = ("--" + boundary).getBytes("ISO-8859-1");
        int pos = indexOf(body, sep, 0);
        while (pos >= 0) {
            int p = pos + sep.length;
            if (p + 1 < body.length && body[p] == '-' && body[p + 1] == '-') break;
            if (p + 1 < body.length && body[p] == '\r' && body[p + 1] == '\n') p += 2;
            int he = indexOf(body, CRLF2, p);
            if (he < 0) break;
            String headText = new String(body, p, he - p, "UTF-8");
            int start = he + 4;
            int next = indexOf(body, sep, start);
            if (next < 0) break;
            int end = next;
            if (end - 2 >= start && body[end - 2] == '\r' && body[end - 1] == '\n') end -= 2;
            String saved = savePart(headText, body, start, end);
            if (saved != null) return saved;
            pos = next;
        }
        return null;
    }

    private String savePart(String headText, byte[] body, int start, int end) throws Exception {
        String lower = headText.toLowerCase(Locale.US);
        String name = null;
        int fi = lower.indexOf("filename=\"");
        if (fi >= 0) {
            int s2 = fi + 10;
            int e2 = headText.indexOf('"', s2);
            if (e2 > s2) name = headText.substring(s2, e2);
        }
        if (name == null || name.length() == 0) return null;
        if (end - start <= 0) return null;

        String ctype = "";
        int ci = lower.indexOf("content-type:");
        if (ci >= 0) {
            int e3 = lower.indexOf("\r\n", ci);
            ctype = headText.substring(ci + 13, e3 < 0 ? headText.length() : e3).trim().toLowerCase(Locale.US);
        }
        String ext = extOf(name);
        boolean video = isVideo(ext) || (!isImage(ext) && ctype.startsWith("video/"));
        boolean image = isImage(ext) || (!isVideo(ext) && ctype.startsWith("image/"));
        if (!isVideo(ext) && !isImage(ext)) ext = image ? ".jpg" : (video ? ".mp4" : "");
        if (ext.length() == 0) return null;

        String base = name;
        int dot = base.lastIndexOf('.');
        if (dot > 0) base = base.substring(0, dot);
        base = base.replaceAll("[\\\\/:*?\"<>|\\s]+", "_");
        if (base.length() > 24) base = base.substring(0, 24);
        if (base.length() == 0) base = "素材";

        String save = System.currentTimeMillis() + "_" + base + ext;
        File f = new File(dir, save);
        FileOutputStream fo = new FileOutputStream(f);
        fo.write(body, start, end - start);
        fo.flush();
        fo.close();
        if (listener != null) listener.onUploaded(save);
        return save;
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
     * 按「别人能不能连到」排序返回地址：
     * 1) 车机作为客户端连着的 Wi-Fi / 有线（手机在同一网里，必通）
     * 2) 其它真实网卡
     * 3) 车机自己热点（只有手机连车机热点时才通）
     */
    public static java.util.List<String> localIps() {
        return localIps(null);
    }

    public static java.util.List<String> localIps(Context ctx) {
        java.util.List<String> sta = new java.util.ArrayList<String>();
        java.util.List<String> ap = new java.util.ArrayList<String>();

        // 1) 当前「活动网络」的地址最可靠：车机连热点时它就是 wlan 的地址
        if (ctx != null) {
            try {
                android.net.ConnectivityManager cm = (android.net.ConnectivityManager)
                        ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
                android.net.Network n = cm.getActiveNetwork();
                android.net.NetworkCapabilities nc = cm.getNetworkCapabilities(n);
                if (nc != null && (nc.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI)
                        || nc.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET))) {
                    android.net.LinkProperties lp = cm.getLinkProperties(n);
                    if (lp != null) {
                        for (android.net.LinkAddress la : lp.getLinkAddresses()) {
                            InetAddress a = la.getAddress();
                            if (a instanceof Inet4Address && !a.isLoopbackAddress()) {
                                String ip = a.getHostAddress();
                                if (isLanIp(ip) && !sta.contains(ip)) sta.add(ip);
                            }
                        }
                    }
                }
            } catch (Throwable ignore) { }
        }

        try {
            Enumeration<NetworkInterface> ifs = NetworkInterface.getNetworkInterfaces();
            while (ifs != null && ifs.hasMoreElements()) {
                NetworkInterface ni = ifs.nextElement();
                if (!ni.isUp() || ni.isLoopback()) continue;
                String nm = ni.getName() == null ? "" : ni.getName().toLowerCase(Locale.US);
                // 蜂窝、虚拟、点对点一律不要
                if (nm.startsWith("rmnet") || nm.startsWith("dummy") || nm.startsWith("tun")
                        || nm.startsWith("ccmni") || nm.startsWith("p2p") || nm.startsWith("veth")
                        || nm.startsWith("docker") || nm.startsWith("sit") || nm.startsWith("ip6tnl")) continue;
                // 车机自己开的热点：只有手机连它才通，排到最后
                boolean isAp = nm.startsWith("ap") || nm.startsWith("softap")
                        || nm.startsWith("swlan") || nm.contains("softap");
                Enumeration<InetAddress> as = ni.getInetAddresses();
                while (as.hasMoreElements()) {
                    InetAddress ad = as.nextElement();
                    if (ad instanceof Inet4Address && !ad.isLoopbackAddress() && !ad.isLinkLocalAddress()) {
                        String ip = ad.getHostAddress();
                        if (!isLanIp(ip)) continue;
                        java.util.List<String> box = isAp ? ap : sta;
                        if (!sta.contains(ip) && !ap.contains(ip)) box.add(ip);
                    }
                }
            }
        } catch (Throwable ignore) { }

        sta.addAll(ap);
        return sta;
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
            + "<p>传好后在车机上点「关闭」，回到「自定义背景 → 自定义」或换宠面板就能看到。</p>"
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
