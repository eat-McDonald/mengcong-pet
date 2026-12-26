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
    private ServerSocket server;
    private volatile boolean running = false;

    public UploadServer(Context ctx, int port, Listener l) {
        File d = new File(ctx.getFilesDir(), "custom");
        if (!d.exists()) d.mkdirs();
        this.dir = d;
        this.port = port;
        this.listener = l;
    }

    public void start() {
        if (running) return;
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
        try {
            server = new ServerSocket(port);
            server.setReuseAddress(true);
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
            Log.w(TAG, "upload server: " + e);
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
            } else {
                respond(s, 200, "text/html; charset=utf-8", PAGE.getBytes("UTF-8"));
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
        String pageHtml = saved != null ? result("已保存：" + saved, true) : result("这个文件类型不支持，换 mp4 或 jpg/png", false);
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

    /** 车机的局域网 IP，找不到返回 null */
    public static String localIp() {
        try {
            Enumeration<NetworkInterface> ifs = NetworkInterface.getNetworkInterfaces();
            while (ifs != null && ifs.hasMoreElements()) {
                NetworkInterface ni = ifs.nextElement();
                if (!ni.isUp() || ni.isLoopback()) continue;
                String nm = ni.getName() == null ? "" : ni.getName().toLowerCase(Locale.US);
                if (nm.startsWith("rmnet") || nm.startsWith("dummy") || nm.startsWith("tun")) continue;
                Enumeration<InetAddress> as = ni.getInetAddresses();
                while (as.hasMoreElements()) {
                    InetAddress ad = as.nextElement();
                    if (ad instanceof Inet4Address && !ad.isLoopbackAddress() && !ad.isLinkLocalAddress()) {
                        String ip = ad.getHostAddress();
                        if (ip.startsWith("192.168.") || ip.startsWith("10.") || ip.startsWith("172.")) return ip;
                    }
                }
            }
        } catch (Throwable ignore) { }
        return null;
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
            + "<h1>给车机换背景</h1>"
            + "<div class=\"c\"><form method=\"post\" action=\"/upload\" enctype=\"multipart/form-data\">"
            + "<input type=\"file\" name=\"f\" accept=\"video/*,image/*\" required>"
            + "<button type=\"submit\">上传</button></form>"
            + "<p>视频用 mp4（H.264 最稳），图片 jpg / png。一次传一个，传完可以接着传。</p></div>"
            + "<p>传好后在车机上点「关闭」，回到「自定义背景 → 自定义」就能看到。</p>"
            + "</body></html>";
}
